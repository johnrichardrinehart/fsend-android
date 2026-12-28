//go:build cgo

package main

/*
#include "jni_bridge.h"
*/
import "C"

type jniPumpMessage struct {
	isAccept bool
	payload  string
	reply    chan bool
}

// FsendGoInitJSON initializes writable storage paths and Android API level from JNI.
//
//export FsendGoInitJSON
func FsendGoInitJSON(sdkInt C.int, configJSON *C.char) *C.char {
	err := MobileInitJSON(int(sdkInt), C.GoString(configJSON))
	if err != nil {
		return C.CString(err.Error())
	}
	return C.CString("")
}

// FsendGoVersion returns the fsend version string to JNI callers.
//
//export FsendGoVersion
func FsendGoVersion() *C.char {
	return C.CString(MobileVersion())
}

// FsendGoValidateCode checks a share code from JNI callers.
//
//export FsendGoValidateCode
func FsendGoValidateCode(code *C.char) C.int {
	if MobileValidateCode(C.GoString(code)) {
		return 1
	}
	return 0
}

// FsendGoCancel cancels an active session from JNI callers.
//
//export FsendGoCancel
func FsendGoCancel(sessionID C.int64_t) {
	MobileCancelSession(int64(sessionID))
}

// FsendGoRunSession runs a send or receive session while dispatching all JNI
// callbacks on the calling JVM thread's JNIEnv.
//
//export FsendGoRunSession
func FsendGoRunSession(
	sessionID C.int64_t,
	reqJSON *C.char,
	isSend C.int,
	target *C.struct_fsend_jni_target,
) *C.char {
	goReq := C.GoString(reqJSON)
	goID := int64(sessionID)

	pump := make(chan jniPumpMessage, 64)
	doneErr := make(chan error, 1)

	cb := MobileCallbacks{
		OnEvent: func(evJSON string) {
			pump <- jniPumpMessage{payload: evJSON}
		},
		OnAccept: func(offerJSON string) bool {
			reply := make(chan bool, 1)
			pump <- jniPumpMessage{
				isAccept: true,
				payload:  offerJSON,
				reply:    reply,
			}
			return <-reply
		},
	}

	go func() {
		var err error
		if isSend != 0 {
			err = MobileRunSend(goID, goReq, cb)
		} else {
			err = MobileRunReceive(goID, goReq, cb)
		}
		close(pump)
		doneErr <- err
	}()

	for msg := range pump {
		cstr := C.CString(msg.payload)
		if msg.isAccept {
			ok := C.fsend_jni_ask_accept_take(target, cstr)
			msg.reply <- bool(ok)
		} else {
			C.fsend_jni_emit_event_take(target, cstr)
		}
	}

	if err := <-doneErr; err != nil {
		return C.CString(err.Error())
	}
	return C.CString("")
}
