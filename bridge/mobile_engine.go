package main

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"sync"
	"time"

	"github.com/wlynxg/anet"

	codepkg "github.com/polius/fsend/internal/code"
	"github.com/polius/fsend/internal/config"
	"github.com/polius/fsend/internal/connpath"
	"github.com/polius/fsend/internal/fserrors"
	"github.com/polius/fsend/internal/landisc"
	"github.com/polius/fsend/internal/quicconn"
	"github.com/polius/fsend/internal/retry"
	"github.com/polius/fsend/internal/transfer"
	"github.com/polius/fsend/internal/version"
	"github.com/polius/fsend/internal/wire"
)

const (
	mobileProgressInterval = 50 * time.Millisecond
	maxInlineTextBytes     = 256 * 1024
	mobileDefaultServer    = "fsend.johnrinehart.dev:443"
)

// MobileSendRequest configures one mobile send session.
type MobileSendRequest struct {
	Paths          []string `json:"paths,omitempty"`
	Text           string   `json:"text,omitempty"`
	Password       string   `json:"password,omitempty"`
	Server         string   `json:"server,omitempty"`
	ServerPassword string   `json:"serverPassword,omitempty"`
	DeviceName     string   `json:"deviceName,omitempty"`
	LocalOnly      bool     `json:"localOnly,omitempty"`
}

// MobileReceiveRequest configures one mobile receive session.
type MobileReceiveRequest struct {
	Code           string `json:"code"`
	DestDir        string `json:"destDir"`
	Password       string `json:"password,omitempty"`
	Server         string `json:"server,omitempty"`
	ServerPassword string `json:"serverPassword,omitempty"`
	DeviceName     string `json:"deviceName,omitempty"`
	LocalOnly      bool   `json:"localOnly,omitempty"`
	AutoAccept     bool   `json:"autoAccept,omitempty"`
	Overwrite      bool   `json:"overwrite,omitempty"`
}

// MobileEvent is serialized as JSON and delivered to the host UI listener.
type MobileEvent struct {
	Type          string   `json:"type"`
	Phase         string   `json:"phase,omitempty"`
	Code          string   `json:"code,omitempty"`
	DisplayName   string   `json:"displayName,omitempty"`
	Peer          string   `json:"peer,omitempty"`
	Route         string   `json:"route,omitempty"`
	Message       string   `json:"message,omitempty"`
	Text          string   `json:"text,omitempty"`
	DestDir       string   `json:"destDir,omitempty"`
	Files         []string `json:"files,omitempty"`
	Bytes         uint64   `json:"bytes,omitempty"`
	TotalBytes    uint64   `json:"totalBytes,omitempty"`
	TotalFiles    int      `json:"totalFiles,omitempty"`
	VerifiedFiles int      `json:"verifiedFiles,omitempty"`
}

// MobileOfferFile describes one file offered to the receiver prompt.
type MobileOfferFile struct {
	Path   string `json:"path"`
	Size   uint64 `json:"size"`
	Status string `json:"status"`
}

// MobileOffer describes an incoming transfer presented for user consent.
type MobileOffer struct {
	Peer        string            `json:"peer"`
	DisplayName string            `json:"displayName"`
	Route       string            `json:"route"`
	IsText      bool              `json:"isText"`
	HasPassword bool              `json:"hasPassword"`
	FileCount   int               `json:"fileCount"`
	TotalBytes  uint64            `json:"totalBytes"`
	Files       []MobileOfferFile `json:"files,omitempty"`
}

// MobileCallbacks receives structured events and consent prompts for a session.
type MobileCallbacks struct {
	OnEvent  func(eventJSON string)
	OnAccept func(offerJSON string) bool
}

var (
	mobileSessionsMu sync.Mutex
	mobileSessions   = make(map[int64]context.CancelFunc)
)

func registerMobileSession(sessionID int64) (context.Context, func()) {
	ctx, cancel := context.WithCancel(context.Background())
	mobileSessionsMu.Lock()
	if prev, ok := mobileSessions[sessionID]; ok {
		prev()
	}
	mobileSessions[sessionID] = cancel
	mobileSessionsMu.Unlock()
	cleanup := func() {
		mobileSessionsMu.Lock()
		delete(mobileSessions, sessionID)
		mobileSessionsMu.Unlock()
		cancel()
	}
	return ctx, cleanup
}

// MobileCancelSession cancels an active send or receive session by ID.
func MobileCancelSession(sessionID int64) {
	mobileSessionsMu.Lock()
	cancel, ok := mobileSessions[sessionID]
	mobileSessionsMu.Unlock()
	if ok {
		cancel()
	}
}

// MobileInitConfig holds writable app directories passed from JNI initialization.
type MobileInitConfig struct {
	FilesDir string `json:"filesDir"`
	CacheDir string `json:"cacheDir"`
}

// MobileInitJSON decodes configJSON and configures writable storage paths and SDK level.
func MobileInitJSON(sdkInt int, configJSON string) error {
	var cfg MobileInitConfig
	if err := json.Unmarshal([]byte(configJSON), &cfg); err != nil {
		return fmt.Errorf("invalid init config: %w", err)
	}
	return MobileInit(cfg.FilesDir, cfg.CacheDir, sdkInt)
}

// MobileInit configures writable Android app directories and Android API level.
func MobileInit(filesDir, cacheDir string, sdkInt int) error {
	if filesDir != "" {
		cfgDir := filepath.Join(filesDir, "config")
		if err := os.MkdirAll(cfgDir, 0o700); err != nil {
			return fmt.Errorf("creating config dir: %w", err)
		}
		_ = os.Setenv("HOME", filesDir)
		_ = os.Setenv("XDG_CONFIG_HOME", cfgDir)
		config.SetPathForTesting(filepath.Join(cfgDir, "fsend", "config.json"))
	}
	if cacheDir != "" {
		if err := os.MkdirAll(cacheDir, 0o700); err != nil {
			return fmt.Errorf("creating cache dir: %w", err)
		}
		_ = os.Setenv("XDG_CACHE_HOME", cacheDir)
	}
	if sdkInt > 0 {
		anet.SetAndroidVersion(uint(sdkInt))
	}
	return nil
}

// MobileVersion returns the fsend engine version string.
func MobileVersion() string {
	return version.String()
}

// MobileValidateCode reports whether c has valid fsend share-code syntax and check digits.
func MobileValidateCode(c string) bool {
	normalized := strings.ToLower(strings.TrimSpace(c))
	return codepkg.Validate(normalized) == nil
}

func emitMobileEvent(cb MobileCallbacks, ev MobileEvent) {
	if cb.OnEvent == nil {
		return
	}
	b, err := json.Marshal(ev)
	if err != nil {
		return
	}
	cb.OnEvent(string(b))
}

func resolveMobileConfig(serverOverrideStr, serverPasswordStr string) (*config.Config, error) {
	trimmed := strings.TrimSpace(serverOverrideStr)
	pw := strings.TrimRight(serverPasswordStr, "\r\n")
	if addrPart, inlinePw, hasComma := strings.Cut(trimmed, ","); hasComma {
		trimmed = strings.TrimSpace(addrPart)
		if pw == "" {
			pw = strings.TrimRight(inlinePw, "\r\n")
		}
	}
	savedCfg, _ := config.Load()
	savedServer := mobileDefaultServer
	savedPw := ""
	if savedCfg != nil {
		if savedCfg.Server != "" {
			savedServer = savedCfg.Server
		}
		savedPw = savedCfg.ServerPassword
	}
	if trimmed == "" {
		if pw == "" {
			pw = savedPw
		}
		return &config.Config{
			SchemaVersion:  config.SchemaVersion,
			Server:         savedServer,
			ServerPassword: pw,
		}, nil
	}
	s, err := normalizeServer(trimmed)
	if err != nil {
		return nil, err
	}
	if pw == "" && savedPw != "" && strings.EqualFold(serverHostname(s), serverHostname(savedServer)) {
		pw = savedPw
	}
	return &config.Config{
		SchemaVersion:  config.SchemaVersion,
		Server:         s,
		ServerPassword: pw,
	}, nil
}

// MobileRunSend executes a complete fsend send session with mobile callbacks.
func MobileRunSend(sessionID int64, reqJSON string, cb MobileCallbacks) error {
	var req MobileSendRequest
	if err := json.Unmarshal([]byte(reqJSON), &req); err != nil {
		return fmt.Errorf("invalid send request: %w", err)
	}
	ctx, cleanup := registerMobileSession(sessionID)
	defer cleanup()

	cfg, err := resolveMobileConfig(req.Server, req.ServerPassword)
	if err != nil {
		return err
	}

	f := &flags{
		quiet:    true,
		textArg:  req.Text,
		passArg:  req.Password,
		hostname: strings.TrimSpace(req.DeviceName),
		local:    req.LocalOnly,
	}
	if req.LocalOnly {
		f.mode = modeLocal
	}

	plan, err := collectPlan(f, req.Paths)
	if err != nil {
		return err
	}

	shareCode, err := codepkg.Generate()
	if err != nil {
		return fmt.Errorf("generating share code: %w", err)
	}

	emitMobileEvent(cb, MobileEvent{
		Type:        "code",
		Phase:       "waiting",
		Code:        shareCode,
		DisplayName: plan.displayName,
		TotalFiles:  plan.totalFiles,
		TotalBytes:  plan.totalBytes,
	})

	sess := &sendSession{
		key:    codeKey(shareCode),
		budget: newPairBudget(shareCode),
	}
	return mobileSendLoop(ctx, f, plan, sess, cfg, cb)
}

func mobileSendLoop(ctx context.Context, f *flags, plan *sendPlan, sess *sendSession, cfg *config.Config, cb MobileCallbacks) error {
	transferDropped := false
	for {
		err := mobileSendRound(ctx, f, plan, sess, cfg, cb)
		if err == nil {
			return nil
		}
		if ctx.Err() != nil {
			return ctx.Err()
		}
		_, resumed := sess.current()
		if plan.consumable() || !resumed || !errors.Is(err, fserrors.ErrTransientFailure) {
			if transferDropped && errors.Is(err, fserrors.ErrServerUnreachable) {
				return fmt.Errorf("%w: %v", fserrors.ErrTransientFailure, err)
			}
			return err
		}
		transferDropped = true
		emitMobileEvent(cb, MobileEvent{
			Type:    "status",
			Phase:   "reconnecting",
			Message: "Connection interrupted; waiting for receiver to reconnect",
		})
	}
}

func mobileSendRound(ctx context.Context, f *flags, plan *sendPlan, sess *sendSession, cfg *config.Config, cb MobileCallbacks) error {
	pairCtx, cancelPair := context.WithCancel(ctx)
	defer cancelPair()

	charge := func() bool { return sess.budget.failPassword() }
	key, resumed := sess.current()
	round := &sendRound{key: key, resume: resumed}

	lanCh := make(chan sendPairOutcome, 1)
	serverCh := make(chan sendPairOutcome, 1)
	serverDownCh := make(chan error, 1)

	lanDisabled := f.mode == modeDirect || f.mode == modeRelay
	serverDisabled := f.mode == modeLocal

	if !lanDisabled {
		go func() {
			p, err := pairOverLAN(pairCtx, key, sess.budget)
			lanCh <- sendPairOutcome{lan: p, err: err}
		}()
	}
	if !serverDisabled {
		var onDown func(error)
		if !lanDisabled {
			onDown = func(err error) {
				select {
				case serverDownCh <- err:
				default:
				}
			}
		}
		go func() {
			p, err := pairOverInternet(pairCtx, f, round, sess.budget, cfg, onDown, nil)
			serverCh <- sendPairOutcome{server: p, err: err}
		}()
	}

	ttl := time.NewTimer(pairTTL)
	defer ttl.Stop()

	lanDone := lanDisabled
	serverDone := serverDisabled
	var lanErr, serverErr, serverDownErr error
	var winner sendPairOutcome
	winnerPicked := false

	abort := func(err error) error {
		cancelPair()
		drainBoth(lanCh, serverCh, lanDone, serverDone)
		return err
	}

	for !winnerPicked && (!lanDone || !serverDone) {
		select {
		case <-ctx.Done():
			return abort(ctx.Err())
		case <-ttl.C:
			return abort(fserrors.ErrSessionExpired)
		case err := <-serverDownCh:
			serverDownErr = err
			if lanDone && lanErr != nil && !errors.Is(lanErr, context.Canceled) {
				return abort(pickFinalSendError(lanErr, err))
			}
			emitMobileEvent(cb, MobileEvent{
				Type:    "status",
				Phase:   "lan_only",
				Message: "Pairing server unavailable; waiting on local network",
			})
		case res := <-lanCh:
			lanDone = true
			if res.err == nil {
				winner = res
				winnerPicked = true
				continue
			}
			lanErr = res.err
			if errors.Is(lanErr, context.Canceled) {
				continue
			}
			if errors.Is(lanErr, fserrors.ErrTooManyPairingFailures) {
				return abort(lanErr)
			}
			if serverDownErr != nil {
				return abort(pickFinalSendError(lanErr, serverDownErr))
			}
		case res := <-serverCh:
			serverDone = true
			if res.err == nil {
				winner = res
				winnerPicked = true
				continue
			}
			serverErr = res.err
			if errors.Is(serverErr, context.Canceled) {
				continue
			}
			if errors.Is(serverErr, fserrors.ErrTooManyPairingFailures) || errors.Is(serverErr, errPairedGone) {
				return abort(serverErr)
			}
		}
	}

	if !winnerPicked {
		cancelPair()
		return pickFinalSendError(lanErr, serverErr)
	}

	round.paired.Store(true)
	newKey := sess.paired(winner.firstRes().Streams.Binding)
	winner.listener().SetSecret(newKey.secret)
	cancelPair()

	var loserDone sync.WaitGroup
	loserDone.Add(1)
	go func() {
		defer loserDone.Done()
		drainLoser(lanCh, serverCh, winner, lanDone, serverDone)
	}()
	defer loserDone.Wait()

	if winner.lan != nil {
		defer winner.lan.cleanup()
		return mobileSenderTransfer(ctx, f, plan, connpath.FromLAN(), winner.lan.firstRes, func(ctx context.Context) (*quicconn.AcceptResult, error) {
			acceptCtx, cancel := context.WithTimeout(ctx, reacceptTimeout)
			defer cancel()
			return acceptCounting(acceptCtx, winner.lan.listener, "", nil)
		}, charge, cb)
	}

	defer winner.server.cleanup()
	err := mobileSenderTransfer(ctx, f, plan, winner.server.pathInfo, winner.server.firstRes, func(ctx context.Context) (*quicconn.AcceptResult, error) {
		acceptCtx, cancel := context.WithTimeout(ctx, reacceptTimeout)
		defer cancel()
		return acceptCounting(acceptCtx, winner.server.listener, "", nil)
	}, charge, cb)
	if winner.server.pathInfo.Kind == connpath.KindRelay {
		return classifyRelayDrop(ctx, winner.server.sigClient, winner.server.sessionID, winner.server.roleToken, err)
	}
	return err
}

func mobileSenderTransfer(
	ctx context.Context,
	f *flags,
	plan *sendPlan,
	pathInfo connpath.Info,
	firstRes *quicconn.AcceptResult,
	reaccept func(context.Context) (*quicconn.AcceptResult, error),
	charge func() bool,
	cb MobileCallbacks,
) error {
	route := pathInfo.Chip()
	emitMobileEvent(cb, MobileEvent{
		Type:  "status",
		Phase: "paired",
		Route: route,
	})

	var progMu sync.Mutex
	perFile := make(map[uint32]uint64)
	var lastEmit time.Time
	peerName := ""
	verifiedCount := 0

	resetProgress := func() {
		progMu.Lock()
		clear(perFile)
		lastEmit = time.Time{}
		progMu.Unlock()
	}

	recordProgress := func(idx uint32, bytesSent uint64, force bool) {
		progMu.Lock()
		perFile[idx] = bytesSent
		now := time.Now()
		if !force && !lastEmit.IsZero() && now.Sub(lastEmit) < mobileProgressInterval {
			progMu.Unlock()
			return
		}
		lastEmit = now
		var sum uint64
		for _, v := range perFile {
			sum += v
		}
		progMu.Unlock()
		emitMobileEvent(cb, MobileEvent{
			Type:       "progress",
			Phase:      "transferring",
			Peer:       peerName,
			Route:      route,
			Bytes:      sum,
			TotalBytes: plan.totalBytes,
		})
	}

	classify := retry.IsTransient
	retryOpts := retry.Options{}
	if plan.consumable() {
		retryOpts.Attempts = 1
	} else {
		classify = func(err error) bool {
			return !isReceiverClose(err) && !errors.Is(err, errRouteGone) && retry.IsTransient(err)
		}
	}

	current := firstRes
	err := retry.WithBackoff(ctx, retryOpts, classify, func(attempt int) error {
		if attempt > 1 {
			resetProgress()
		}
		if current == nil {
			res, rerr := reaccept(ctx)
			if rerr != nil {
				if ctx.Err() == nil && retry.IsTransient(rerr) {
					return fmt.Errorf("%w: %w: %v", fserrors.ErrTransientFailure, errRouteGone, rerr)
				}
				return rerr
			}
			current = res
		}
		res := current
		current = nil
		defer func() {
			if ctx.Err() != nil {
				res.Cancel()
				return
			}
			res.Close()
		}()

		var connCtx context.Context
		if res.Conn != nil {
			connCtx = res.Conn.Context()
		}
		return transfer.Send(ctx, &res.Streams, transfer.SendOptions{
			Conn:          connCtx,
			Hostname:      hostnameOrDefault(f.hostname),
			OS:            runtime.GOOS,
			ClientVersion: version.Version,
			Mode:          plan.mode,
			Sources:       plan.sources,
			Stream:        plan.stream,
			IsText:        plan.isText,
			DisplayName:   plan.displayName,
			Password:      f.passArg,
			ProgressFn: func(idx uint32, b uint64) {
				recordProgress(idx, b, b > 0 && b == plan.totalBytes)
			},
			OnResume: func(idx uint32, offset, _ uint64) {
				recordProgress(idx, offset, true)
			},
			OnPeer: func(host string, accepted bool) {
				peerName = sanitizeForDisplay(host, 128)
				phase := "awaiting_accept"
				if !accepted {
					phase = "declined"
				}
				emitMobileEvent(cb, MobileEvent{
					Type:  "status",
					Phase: phase,
					Peer:  peerName,
					Route: route,
				})
			},
			OnAccepted: func() {
				emitMobileEvent(cb, MobileEvent{
					Type:  "status",
					Phase: "transferring",
					Peer:  peerName,
					Route: route,
				})
			},
			OnPasswordFail: charge,
			OnVerified: func(n int) {
				verifiedCount = n
			},
		})
	})
	if err != nil {
		return err
	}

	emitMobileEvent(cb, MobileEvent{
		Type:          "done",
		Phase:         "completed",
		Peer:          peerName,
		Route:         route,
		Bytes:         plan.totalBytes,
		TotalBytes:    plan.totalBytes,
		TotalFiles:    plan.totalFiles,
		VerifiedFiles: verifiedCount,
	})
	return nil
}

// MobileRunReceive executes a complete fsend receive session with mobile callbacks.
func MobileRunReceive(sessionID int64, reqJSON string, cb MobileCallbacks) error {
	var req MobileReceiveRequest
	if err := json.Unmarshal([]byte(reqJSON), &req); err != nil {
		return fmt.Errorf("invalid receive request: %w", err)
	}
	normalizedCode := strings.ToLower(strings.TrimSpace(req.Code))
	if err := codepkg.Validate(normalizedCode); err != nil {
		return fserrors.ErrInvalidCodeFormat
	}
	if strings.TrimSpace(req.DestDir) == "" {
		return fmt.Errorf("%w: destination directory is required", fserrors.ErrUsage)
	}
	if err := os.MkdirAll(req.DestDir, 0o755); err != nil {
		return fmt.Errorf("creating destination directory: %w", err)
	}

	ctx, cleanup := registerMobileSession(sessionID)
	defer cleanup()

	cfg, err := resolveMobileConfig(req.Server, req.ServerPassword)
	if err != nil {
		return err
	}

	unlock, err := lockReceive(normalizedCode)
	if err != nil {
		return err
	}
	defer unlock()

	f := &flags{
		quiet:     true,
		outDir:    req.DestDir,
		passArg:   req.Password,
		hostname:  strings.TrimSpace(req.DeviceName),
		local:     req.LocalOnly,
		yes:       req.AutoAccept,
		overwrite: req.Overwrite,
		rename:    !req.Overwrite,
	}
	if req.LocalOnly {
		f.mode = modeLocal
	}

	emitMobileEvent(cb, MobileEvent{
		Type:  "status",
		Phase: "connecting",
		Code:  normalizedCode,
	})

	rs := newRecvSession(normalizedCode)
	var dropErr error
	for round := 0; ; round++ {
		link, lerr := mobileDiscoverSender(ctx, f, cfg, rs)
		if lerr != nil {
			if dropErr != nil && errors.Is(lerr, fserrors.ErrCodeNotFound) {
				return dropErr
			}
			return lerr
		}
		err = mobileReceiveOver(ctx, f, req, rs, link, round < maxRepairRounds, cb)
		if err != nil && !rs.resumed && link.leave != nil {
			link.leave()
		}
		link.close()
		if err == nil {
			forgetResumeKey(normalizedCode)
			return nil
		}
		if ctx.Err() != nil {
			return ctx.Err()
		}
		if round >= maxRepairRounds || !rs.resumed || !errors.Is(err, fserrors.ErrTransientFailure) {
			return err
		}
		dropErr = err
		emitMobileEvent(cb, MobileEvent{
			Type:    "status",
			Phase:   "reconnecting",
			Message: "Connection lost; searching for sender again",
		})
	}
}

func mobileDiscoverSender(ctx context.Context, f *flags, cfg *config.Config, rs *recvSession) (*recvLink, error) {
	lanCtx, cancelLAN := context.WithCancel(ctx)
	defer cancelLAN()
	lanCh := make(chan lanResult, 1)
	go func() {
		q, err := landisc.Query(lanCtx, rs.key.rendezvous, lanQueryWindow)
		lanCh <- lanResult{q, err}
	}()

	if f.mode == modeLocal {
		select {
		case r := <-lanCh:
			if r.err == nil {
				if link := dialLAN(ctx, f, rs, r.q, nil); link != nil {
					return link, nil
				}
			}
		case <-ctx.Done():
			return nil, ctx.Err()
		}
		return nil, fmt.Errorf("%w: not found on the local network (--local)", fserrors.ErrCodeNotFound)
	}

	head := time.NewTimer(lanHeadStart)
	defer head.Stop()
	race := (<-chan lanResult)(lanCh)
	select {
	case r := <-lanCh:
		race = nil
		if r.err == nil {
			if link := dialLAN(ctx, f, rs, r.q, nil); link != nil {
				return link, nil
			}
		}
	case <-head.C:
	case <-ctx.Done():
		return nil, ctx.Err()
	}

	client, _, err := signalingClient(cfg)
	if err != nil {
		return nil, err
	}
	opts := joinOpts{budget: joinRetryBudget, lan: race}
	if rs.resumed {
		opts.budget, opts.retryClaimed = resumeJoinBudget, true
	}
	for {
		joined, hit, jerr := joinRace(ctx, client, rs.key.rendezvous, f, nil, opts)
		if hit != nil {
			if link := dialLAN(ctx, f, rs, hit, nil); link != nil {
				return link, nil
			}
			opts.lan = nil
			continue
		}
		if jerr != nil {
			return nil, jerr
		}
		cancelLAN()
		link, lerr := linkViaInternet(ctx, f, client, joined)
		if lerr != nil {
			leaveSession(client, joined)
			return nil, lerr
		}
		link.leave = func() { leaveSession(client, joined) }
		return link, nil
	}
}

func mobileReceiveOver(
	ctx context.Context,
	f *flags,
	req MobileReceiveRequest,
	rs *recvSession,
	link *recvLink,
	canRediscover bool,
	cb MobileCallbacks,
) error {
	route := link.path.Chip()
	emitMobileEvent(cb, MobileEvent{
		Type:  "status",
		Phase: "paired",
		Route: route,
	})

	isTransient := func(err error) bool {
		if errors.Is(err, quicconn.ErrUnconfirmed) || errors.Is(err, fserrors.ErrPeerAuthFailed) {
			return false
		}
		return !errors.Is(err, errRouteGone) && retry.IsTransient(err)
	}

	var stateMu sync.Mutex
	perFile := make(map[uint32]uint64)
	var savedFiles []string
	var lastEmit time.Time
	var totalOffered uint64
	var peerName string
	var incomingIsText bool
	verifiedFiles := 0

	err := retry.WithBackoff(ctx, retry.Options{}, isTransient, func(attempt int) error {
		if attempt > 1 {
			stateMu.Lock()
			clear(perFile)
			lastEmit = time.Time{}
			stateMu.Unlock()
		}
		res := link.first
		link.first = nil
		if res == nil {
			var derr error
			res, derr = link.dial(ctx, rs.key.secret)
			if derr != nil {
				if canRediscover && rs.resumed && isTransient(derr) {
					return fmt.Errorf("%w: %w: dialing sender: %v", fserrors.ErrTransientFailure, errRouteGone, derr)
				}
				return fmt.Errorf("dialing sender: %w", derr)
			}
		}
		defer res.Close()
		rs.paired(res.Streams.Binding)

		connCtx, stop := context.WithCancel(ctx)
		defer stop()
		if res.Conn != nil {
			defer context.AfterFunc(res.Conn.Context(), stop)()
		}

		conflictPolicy := transfer.ConflictRename
		if req.Overwrite {
			conflictPolicy = transfer.ConflictReplace
		}

		recvErr := transfer.Recv(connCtx, &res.Streams, transfer.RecvOptions{
			Hostname:      hostnameOrDefault(f.hostname),
			OS:            runtime.GOOS,
			ClientVersion: version.Version,
			TargetDir:     req.DestDir,
			Conflict:      conflictPolicy,
			Overwrite:     req.Overwrite,
			Password:      req.Password,
			Accept: func(hello wire.SenderHello, summary transfer.ClassifySummary) bool {
				peer := sanitizeForDisplay(hello.Hostname, 128)
				disp := sanitizeForDisplay(hello.DisplayName, 128)
				stateMu.Lock()
				peerName = peer
				incomingIsText = hello.Mode == wire.ModeStream && hello.IsText
				totalOffered = summary.BytesToRecv
				stateMu.Unlock()

				if req.AutoAccept || cb.OnAccept == nil {
					emitMobileEvent(cb, MobileEvent{
						Type:        "status",
						Phase:       "transferring",
						Peer:        peer,
						Route:       route,
						DisplayName: disp,
						TotalFiles:  len(summary.Files),
						TotalBytes:  summary.BytesToRecv,
					})
					return true
				}

				files := make([]MobileOfferFile, 0, min(len(summary.Files), 32))
				for i := 0; i < len(summary.Files) && i < 32; i++ {
					sf := summary.Files[i]
					files = append(files, MobileOfferFile{
						Path:   sanitizeForDisplay(sf.RelativePath, 160),
						Size:   sf.Size,
						Status: sf.Status,
					})
				}
				offer := MobileOffer{
					Peer:        peer,
					DisplayName: disp,
					Route:       route,
					IsText:      hello.Mode == wire.ModeStream && hello.IsText,
					HasPassword: hello.HasPassword,
					FileCount:   len(summary.Files),
					TotalBytes:  summary.BytesToRecv,
					Files:       files,
				}
				b, merr := json.Marshal(offer)
				if merr != nil {
					return false
				}
				ok := cb.OnAccept(string(b))
				if ok {
					emitMobileEvent(cb, MobileEvent{
						Type:        "status",
						Phase:       "transferring",
						Peer:        peer,
						Route:       route,
						DisplayName: disp,
						TotalFiles:  len(summary.Files),
						TotalBytes:  summary.BytesToRecv,
					})
				}
				return ok
			},
			ProgressFn: func(idx uint32, written uint64) {
				stateMu.Lock()
				perFile[idx] = written
				now := time.Now()
				if !lastEmit.IsZero() && now.Sub(lastEmit) < mobileProgressInterval {
					stateMu.Unlock()
					return
				}
				lastEmit = now
				var sum uint64
				for _, v := range perFile {
					sum += v
				}
				tot := totalOffered
				peer := peerName
				stateMu.Unlock()
				emitMobileEvent(cb, MobileEvent{
					Type:       "progress",
					Phase:      "transferring",
					Peer:       peer,
					Route:      route,
					Bytes:      sum,
					TotalBytes: tot,
				})
			},
			OnFileDone: func(savedPath, _ string) {
				stateMu.Lock()
				savedFiles = append(savedFiles, savedPath)
				stateMu.Unlock()
			},
			OnFileVerified: func(_ uint32) {
				stateMu.Lock()
				verifiedFiles++
				stateMu.Unlock()
			},
		})
		if recvErr != nil && quicconn.IsCancelClose(recvErr) {
			return fserrors.ErrPeerCancelled
		}
		return recvErr
	})
	if err != nil {
		if link.relay != nil && ctx.Err() == nil {
			return classifyRelayDrop(ctx, link.relay.client, link.relay.sessionID, link.relay.roleToken, err)
		}
		return err
	}

	stateMu.Lock()
	filesCopy := append([]string(nil), savedFiles...)
	isText := incomingIsText
	peer := peerName
	tot := totalOffered
	verified := verifiedFiles
	stateMu.Unlock()

	textPayload := ""
	if isText && len(filesCopy) == 1 {
		if root, rerr := os.OpenRoot(req.DestDir); rerr == nil {
			if rel, relErr := filepath.Rel(req.DestDir, filesCopy[0]); relErr == nil {
				if data, derr := root.ReadFile(rel); derr == nil && len(data) <= maxInlineTextBytes {
					textPayload = string(data)
				}
			}
			_ = root.Close()
		}
	}

	emitMobileEvent(cb, MobileEvent{
		Type:          "done",
		Phase:         "completed",
		Peer:          peer,
		Route:         route,
		DestDir:       req.DestDir,
		Files:         filesCopy,
		Text:          textPayload,
		Bytes:         tot,
		TotalBytes:    tot,
		TotalFiles:    len(filesCopy),
		VerifiedFiles: verified,
	})
	return nil
}
