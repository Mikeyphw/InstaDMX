package igcore

import (
	"context"
	"strings"
	"testing"

	"go.mau.fi/mautrix-meta/pkg/instameow"
	"go.mau.fi/mautrix-meta/pkg/instameow/slidetypes"
)

func TestBuildMuteThreadRequest(t *testing.T) {
	request := buildMuteThreadRequest("thread-id", -1, "otid-1")
	if request.ThreadID != "thread-id" || request.MuteSeconds != -1 || request.OfflineThreadingID != "otid-1" {
		t.Errorf("request = %+v", request)
	}
}

func TestBuildPinThreadRequest(t *testing.T) {
	request := buildPinThreadRequest("thread-id", true)
	if request.ThreadID != "thread-id" || !request.Pin {
		t.Errorf("request = %+v", request)
	}
}

func TestNewMuteResult(t *testing.T) {
	until := int64(-1)
	response := &slidetypes.MuteThreadResponse{}
	response.Data.IsMuted = false
	response.Data.MuteUntil = &until
	response.Data.ThreadID = "long-thread-id"

	result := newMuteResult("thread-id", -1, "otid-1", response)
	if !result.IsMuted {
		t.Error("MuteUntil=-1 should normalize to muted")
	}
	if result.MuteUntilMS != -1 || result.ResponseThreadID != "long-thread-id" {
		t.Errorf("result = %+v", result)
	}

	unmuted := newMuteResult("thread-id", 0, "otid-2", &slidetypes.MuteThreadResponse{})
	if unmuted.IsMuted || unmuted.MuteUntilMS != 0 {
		t.Errorf("unmuted result = %+v", unmuted)
	}
}

func TestSetMutedValidation(t *testing.T) {
	var nilClient *Client
	if _, err := nilClient.SetMuted(context.Background(), "thread-id", -1); err == nil || !strings.Contains(err.Error(), "client is not initialized") {
		t.Errorf("nil client error = %v", err)
	}

	client := &Client{inner: &instameow.Client{}}
	if _, err := client.SetMuted(context.Background(), "", -1); err == nil || !strings.Contains(err.Error(), "thread ID is required") {
		t.Errorf("empty thread error = %v", err)
	}
	if _, err := client.SetMuted(context.Background(), "thread-id", -2); err == nil || !strings.Contains(err.Error(), "mute seconds") {
		t.Errorf("negative seconds error = %v", err)
	}
}

func TestSetPinnedValidation(t *testing.T) {
	var nilClient *Client
	if _, err := nilClient.SetPinned(context.Background(), "thread-id", true); err == nil || !strings.Contains(err.Error(), "client is not initialized") {
		t.Errorf("nil client error = %v", err)
	}

	client := &Client{inner: &instameow.Client{}}
	if _, err := client.SetPinned(context.Background(), "", true); err == nil || !strings.Contains(err.Error(), "thread ID is required") {
		t.Errorf("empty thread error = %v", err)
	}
}

func TestBuildDeleteThreadRequest(t *testing.T) {
	request := buildDeleteThreadRequest("thread-id", true)
	if request.ThreadID != "thread-id" || !request.MarkAsSpam {
		t.Errorf("request = %+v", request)
	}

	plain := buildDeleteThreadRequest("thread-id", false)
	if plain.ThreadID != "thread-id" || plain.MarkAsSpam {
		t.Errorf("plain request = %+v", plain)
	}
}

func TestNewDeleteThreadResult(t *testing.T) {
	response := &slidetypes.DeleteThreadResponse{}
	response.HideThread.ID = "long-thread-id"

	result := newDeleteThreadResult("thread-id", true, response)
	if result.ProtocolVersion != ProtocolVersion || result.ThreadID != "thread-id" || !result.MarkAsSpam || result.ResponseThreadID != "long-thread-id" {
		t.Errorf("result = %+v", result)
	}
}

func TestDeleteThreadValidation(t *testing.T) {
	var nilClient *Client
	if _, err := nilClient.DeleteThread(context.Background(), "thread-id", false); err == nil || !strings.Contains(err.Error(), "client is not initialized") {
		t.Errorf("nil client error = %v", err)
	}

	client := &Client{inner: &instameow.Client{}}
	if _, err := client.DeleteThread(context.Background(), "  ", false); err == nil || !strings.Contains(err.Error(), "thread ID is required") {
		t.Errorf("empty thread error = %v", err)
	}
}

func TestBuildAcceptMessageRequestRequest(t *testing.T) {
	request := buildAcceptMessageRequestRequest("thread-id", "otid-9")
	if request.ThreadID != "thread-id" || request.IGInboxFolder != nil || request.OfflineThreadingID != "otid-9" {
		t.Errorf("request = %+v", request)
	}
}

func TestNewAcceptMessageRequestResult(t *testing.T) {
	response := &slidetypes.AcceptMessageRequestResponse{}
	response.Data.Folder = "INBOX"
	response.Data.SystemFolder = "INBOX"
	response.Data.ThreadID = "long-thread-id"

	result := newAcceptMessageRequestResult("thread-id", "otid-9", response)
	if result.ProtocolVersion != ProtocolVersion || result.ThreadID != "thread-id" ||
		result.Folder != "INBOX" || result.SystemFolder != "INBOX" ||
		result.ResponseThreadID != "long-thread-id" || result.OfflineThreadingID != "otid-9" {
		t.Errorf("result = %+v", result)
	}

	fallback := newAcceptMessageRequestResult("thread-id", "otid-10", &slidetypes.AcceptMessageRequestResponse{})
	if fallback.SystemFolder != FolderInbox {
		t.Errorf("fallback.SystemFolder = %q, want %q", fallback.SystemFolder, FolderInbox)
	}
}

func TestAcceptMessageRequestValidation(t *testing.T) {
	var nilClient *Client
	if _, err := nilClient.AcceptMessageRequest(context.Background(), "thread-id"); err == nil || !strings.Contains(err.Error(), "client is not initialized") {
		t.Errorf("nil client error = %v", err)
	}

	client := &Client{inner: &instameow.Client{}}
	if _, err := client.AcceptMessageRequest(context.Background(), "  "); err == nil || !strings.Contains(err.Error(), "thread ID is required") {
		t.Errorf("empty thread error = %v", err)
	}
}
