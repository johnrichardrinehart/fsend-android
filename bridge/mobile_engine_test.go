package main

import (
	"bytes"
	"context"
	"encoding/json"
	"io"
	"log/slog"
	"net"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"

	codepkg "github.com/polius/fsend/internal/code"
	"github.com/polius/fsend/internal/relay"
	"github.com/polius/fsend/internal/server"
)

func startLocalSignalingServer(t *testing.T) string {
	t.Helper()
	return startLocalSignalingServerWithPassword(t, "")
}

func startLocalSignalingServerWithPassword(t *testing.T, serverPassword string) string {
	t.Helper()
	logger := slog.New(slog.NewTextHandler(io.Discard, nil))
	udpConn, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
	if err != nil {
		t.Fatalf("ListenUDP: %v", err)
	}
	udpAddr, ok := udpConn.LocalAddr().(*net.UDPAddr)
	if !ok {
		_ = udpConn.Close()
		t.Fatal("expected *net.UDPAddr from ListenUDP")
	}
	relaySrv := relay.NewServer(udpConn, relay.ServerConfig{Logger: logger})
	ctx, cancel := context.WithCancel(context.Background())
	relayDone := make(chan struct{})
	go func() {
		_ = relaySrv.Run(ctx)
		close(relayDone)
	}()

	srv := server.New(server.Config{
		Logger:         logger,
		ServerPassword: serverPassword,
	}).WithRelay(relaySrv, udpAddr.Port)
	go srv.StartJanitor(ctx)

	ts := httptest.NewServer(srv.Handler())
	t.Cleanup(func() {
		srv.ReleaseWaiters()
		ts.Close()
		cancel()
		_ = udpConn.Close()
		<-relayDone
	})
	return ts.URL
}

func TestMobileValidateCode(t *testing.T) {
	dir := t.TempDir()
	if err := MobileInit(filepath.Join(dir, "files"), filepath.Join(dir, "cache"), 0); err != nil {
		t.Fatalf("MobileInit: %v", err)
	}
	if MobileVersion() == "" {
		t.Fatal("expected non-empty MobileVersion")
	}
	if MobileValidateCode("not-a-valid-code") {
		t.Fatal("expected invalid code to fail validation")
	}
	cfg, err := resolveMobileConfig("", "")
	if err != nil {
		t.Fatalf("resolveMobileConfig: %v", err)
	}
	if cfg.EffectiveServer() != mobileDefaultServer {
		t.Fatalf("default server = %q, want %q", cfg.EffectiveServer(), mobileDefaultServer)
	}
}

func TestMobileServerPasswordGate(t *testing.T) {
	dir := t.TempDir()
	if err := MobileInit(filepath.Join(dir, "files"), filepath.Join(dir, "cache"), 0); err != nil {
		t.Fatalf("MobileInit: %v", err)
	}
	const secret = "unit-test-server-password-32-chars"
	srvAddr := startLocalSignalingServerWithPassword(t, secret)

	codeCh := make(chan string, 1)
	sendErrCh := make(chan error, 1)
	sendReq, err := json.Marshal(MobileSendRequest{
		Text:           "authenticated-relay-payload",
		Server:         srvAddr,
		ServerPassword: secret,
		DeviceName:     "pixel-authed",
	})
	if err != nil {
		t.Fatalf("Marshal sendReq: %v", err)
	}
	go func() {
		sendErrCh <- MobileRunSend(301, string(sendReq), MobileCallbacks{
			OnEvent: func(evJSON string) {
				var ev MobileEvent
				if uerr := json.Unmarshal([]byte(evJSON), &ev); uerr == nil && ev.Type == "code" {
					codeCh <- ev.Code
				}
			},
		})
	}()

	shareCode := <-codeCh

	unauthReq, err := json.Marshal(MobileReceiveRequest{
		Code:       shareCode,
		DestDir:    filepath.Join(dir, "unauth-out"),
		Server:     srvAddr,
		DeviceName: "unauth-rx",
		AutoAccept: true,
	})
	if err != nil {
		t.Fatalf("Marshal unauthReq: %v", err)
	}
	if uerr := MobileRunReceive(302, string(unauthReq), MobileCallbacks{}); uerr == nil {
		t.Fatal("expected unauthenticated receive to fail against password-gated server")
	}

	var gotText string
	authReq, err := json.Marshal(MobileReceiveRequest{
		Code:           shareCode,
		DestDir:        filepath.Join(dir, "auth-out"),
		Server:         srvAddr,
		ServerPassword: secret,
		DeviceName:     "auth-rx",
		AutoAccept:     true,
	})
	if err != nil {
		t.Fatalf("Marshal authReq: %v", err)
	}
	if aerr := MobileRunReceive(303, string(authReq), MobileCallbacks{
		OnEvent: func(evJSON string) {
			var ev MobileEvent
			if uerr := json.Unmarshal([]byte(evJSON), &ev); uerr == nil && ev.Type == "done" {
				gotText = ev.Text
			}
		},
	}); aerr != nil {
		t.Fatalf("authenticated MobileRunReceive: %v", aerr)
	}
	if serr := <-sendErrCh; serr != nil {
		t.Fatalf("authenticated MobileRunSend: %v", serr)
	}
	if gotText != "authenticated-relay-payload" {
		t.Fatalf("gotText = %q, want authenticated-relay-payload", gotText)
	}
}

func TestMobileSendAndReceiveFile(t *testing.T) {
	dir := t.TempDir()
	if err := MobileInit(filepath.Join(dir, "files"), filepath.Join(dir, "cache"), 0); err != nil {
		t.Fatalf("MobileInit: %v", err)
	}
	srvAddr := startLocalSignalingServer(t)

	srcDir := filepath.Join(dir, "src")
	dstDir := filepath.Join(dir, "dst")
	if err := os.MkdirAll(srcDir, 0o755); err != nil {
		t.Fatalf("MkdirAll src: %v", err)
	}
	payload := bytes.Repeat([]byte("post-quantum-android-fsend-test-payload\n"), 512)
	srcFile := filepath.Join(srcDir, "sample.txt")
	if err := os.WriteFile(srcFile, payload, 0o600); err != nil {
		t.Fatalf("WriteFile: %v", err)
	}

	codeCh := make(chan string, 1)
	sendErrCh := make(chan error, 1)

	sendReq, err := json.Marshal(MobileSendRequest{
		Paths:      []string{srcFile},
		Server:     srvAddr,
		DeviceName: "pixel-sender",
	})
	if err != nil {
		t.Fatalf("Marshal sendReq: %v", err)
	}

	go func() {
		sendErrCh <- MobileRunSend(101, string(sendReq), MobileCallbacks{
			OnEvent: func(evJSON string) {
				var ev MobileEvent
				if uerr := json.Unmarshal([]byte(evJSON), &ev); uerr == nil && ev.Type == "code" {
					select {
					case codeCh <- ev.Code:
					default:
					}
				}
			},
		})
	}()

	var shareCode string
	select {
	case shareCode = <-codeCh:
	case serr := <-sendErrCh:
		t.Fatalf("sender exited early: %v", serr)
	case <-time.After(15 * time.Second):
		t.Fatal("timed out waiting for share code")
	}

	if !MobileValidateCode(shareCode) {
		t.Fatalf("generated code %q failed MobileValidateCode", shareCode)
	}

	var offerMu sync.Mutex
	var sawOffer MobileOffer
	var doneEvent MobileEvent

	recvReq, err := json.Marshal(MobileReceiveRequest{
		Code:       shareCode,
		DestDir:    dstDir,
		Server:     srvAddr,
		DeviceName: "framie-receiver",
		AutoAccept: false,
	})
	if err != nil {
		t.Fatalf("Marshal recvReq: %v", err)
	}

	if err := MobileRunReceive(102, string(recvReq), MobileCallbacks{
		OnAccept: func(offerJSON string) bool {
			offerMu.Lock()
			defer offerMu.Unlock()
			_ = json.Unmarshal([]byte(offerJSON), &sawOffer)
			return true
		},
		OnEvent: func(evJSON string) {
			var ev MobileEvent
			if uerr := json.Unmarshal([]byte(evJSON), &ev); uerr == nil && ev.Type == "done" {
				doneEvent = ev
			}
		},
	}); err != nil {
		t.Fatalf("MobileRunReceive: %v", err)
	}

	if serr := <-sendErrCh; serr != nil {
		t.Fatalf("MobileRunSend: %v", serr)
	}

	offerMu.Lock()
	if sawOffer.Peer != "pixel-sender" || sawOffer.FileCount != 1 {
		t.Fatalf("unexpected offer: %+v", sawOffer)
	}
	offerMu.Unlock()

	got, err := os.ReadFile(filepath.Join(dstDir, "sample.txt"))
	if err != nil {
		t.Fatalf("ReadFile received: %v", err)
	}
	if !bytes.Equal(got, payload) {
		t.Fatalf("payload mismatch: got %d bytes, want %d", len(got), len(payload))
	}
	if doneEvent.VerifiedFiles != 1 {
		t.Fatalf("expected 1 verified file, got %+v", doneEvent)
	}
}

func TestMobileSendAndReceiveText(t *testing.T) {
	dir := t.TempDir()
	if err := MobileInit(filepath.Join(dir, "files"), filepath.Join(dir, "cache"), 0); err != nil {
		t.Fatalf("MobileInit: %v", err)
	}
	srvAddr := startLocalSignalingServer(t)

	codeCh := make(chan string, 1)
	sendErrCh := make(chan error, 1)
	wantText := "hello from android fsend text mode"

	sendReq, err := json.Marshal(MobileSendRequest{
		Text:       wantText,
		Server:     srvAddr,
		DeviceName: "pixel-text",
	})
	if err != nil {
		t.Fatalf("Marshal sendReq: %v", err)
	}

	go func() {
		sendErrCh <- MobileRunSend(201, string(sendReq), MobileCallbacks{
			OnEvent: func(evJSON string) {
				var ev MobileEvent
				if uerr := json.Unmarshal([]byte(evJSON), &ev); uerr == nil && ev.Type == "code" {
					codeCh <- ev.Code
				}
			},
		})
	}()

	shareCode := <-codeCh
	var gotText string
	recvReq, err := json.Marshal(MobileReceiveRequest{
		Code:       shareCode,
		DestDir:    filepath.Join(dir, "text-out"),
		Server:     srvAddr,
		DeviceName: "framie-text",
		AutoAccept: true,
	})
	if err != nil {
		t.Fatalf("Marshal recvReq: %v", err)
	}

	if err := MobileRunReceive(202, string(recvReq), MobileCallbacks{
		OnEvent: func(evJSON string) {
			var ev MobileEvent
			if uerr := json.Unmarshal([]byte(evJSON), &ev); uerr == nil && ev.Type == "done" {
				gotText = ev.Text
			}
		},
	}); err != nil {
		t.Fatalf("MobileRunReceive text: %v", err)
	}
	if serr := <-sendErrCh; serr != nil {
		t.Fatalf("MobileRunSend text: %v", serr)
	}
	if gotText != wantText {
		t.Fatalf("received text %q, want %q", gotText, wantText)
	}
}

func renderGridLuma(grid [][]bool, scale, quiet int, invert bool) ([]byte, int) {
	n := len(grid)
	dim := (n + quiet*2) * scale
	bg := byte(255)
	fg := byte(0)
	if invert {
		bg, fg = 0, 255
	}
	img := bytes.Repeat([]byte{bg}, dim*dim)
	for gy := range n {
		for gx := range n {
			if !grid[gy][gx] {
				continue
			}
			for dy := range scale {
				py := (gy+quiet)*scale + dy
				for dx := range scale {
					px := (gx+quiet)*scale + dx
					img[py*dim+px] = fg
				}
			}
		}
	}
	return img, dim
}

func TestMobileQREncodeAndQuircDecode(t *testing.T) {
	validCode, err := codepkg.Generate()
	if err != nil {
		t.Fatalf("code.Generate: %v", err)
	}
	uri := FormatQRPayload(validCode, "fsend.johnrinehart.dev:443", false)
	parsedCode, parsedServer, parsedLocal, err := ParseQRPayload(uri)
	if err != nil {
		t.Fatalf("ParseQRPayload(%q): %v", uri, err)
	}
	if parsedCode != validCode || parsedServer != "fsend.johnrinehart.dev:443" || parsedLocal {
		t.Fatalf("unexpected parsed QR target: code=%q server=%q local=%v", parsedCode, parsedServer, parsedLocal)
	}

	webURL := "https://fsend.johnrinehart.dev/#" + validCode
	webCode, webServer, webLocal, err := ParseQRPayload(webURL)
	if err != nil {
		t.Fatalf("ParseQRPayload(%q): %v", webURL, err)
	}
	if webCode != validCode || webServer != "fsend.johnrinehart.dev" || webLocal {
		t.Fatalf("unexpected parsed web QR target: code=%q server=%q local=%v", webCode, webServer, webLocal)
	}

	payloads := []string{
		validCode,
		uri,
		FormatQRPayload(validCode, "", true),
		strings.Repeat("post-quantum-qr-", 10),
	}
	for _, want := range payloads {
		grid, gerr := EncodeQRMatrix(want)
		if gerr != nil {
			t.Fatalf("EncodeQRMatrix(%d bytes): %v", len(want), gerr)
		}
		if RenderQRTerminal(grid, true) == "" || RenderQRTerminal(grid, false) == "" {
			t.Fatal("expected non-empty terminal QR rendering")
		}
		for _, invert := range []bool{false, true} {
			luma, dim := renderGridLuma(grid, 6, 4, invert)
			got := MobileDecodeQRGrayscale(luma, dim, dim)
			if got != want {
				t.Fatalf("quirc decode (invert=%v, len=%d) = %q, want %q", invert, len(want), got, want)
			}
		}
	}
}
