package igcore

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"strings"
	"testing"
	"time"

	"github.com/rs/zerolog"
	"go.mau.fi/mautrix-meta/pkg/instameow/slidetypes"
)

func testCookies(t *testing.T, dsUserID string) *Client {
	t.Helper()
	return testClientWithEvents(t, dsUserID, nil)
}

func testClientWithEvents(t *testing.T, dsUserID string, onEvent func(Event)) *Client {
	t.Helper()
	raw := `{"sessionid":"sess-1","csrftoken":"csrf-1","ds_user_id":"` + dsUserID + `"}`
	cs, err := ParseCookies([]byte(raw))
	if err != nil {
		t.Fatalf("ParseCookies: %v", err)
	}
	client, err := New(cs, Options{
		LogLevel:  zerolog.Disabled,
		LogOutput: io.Discard,
		OnEvent:   onEvent,
	})
	if err != nil {
		t.Fatalf("New: %v", err)
	}
	return client
}

func sampleReconnectionState(t *testing.T, timestamp time.Time, viewerID, viewerFBID, eimu string) json.RawMessage {
	t.Helper()
	payload := map[string]any{
		"Configs": map[string]any{
			"BrowserConfigTable": map[string]any{
				"PolarisViewer": map[string]any{
					"id": viewerID,
					"data": map[string]any{
						"fbid": viewerFBID,
					},
				},
				"CurrentUserInitialData": map[string]any{
					"NON_FACEBOOK_USER_ID": viewerFBID,
					"IG_USER_EIMU":         eimu,
				},
				"LSD": map[string]any{
					"token": "secret-lsd-token-xyz",
				},
			},
		},
		"Timestamp": timestamp.UTC().Format(time.RFC3339Nano),
	}
	data, err := json.Marshal(payload)
	if err != nil {
		t.Fatalf("marshal sample reconnection state: %v", err)
	}
	return data
}

func TestSyncStateExportAndResume(t *testing.T) {
	var events []Event
	source := testClientWithEvents(t, "123456", func(event Event) {
		events = append(events, event)
	})
	source.mu.Lock()
	source.ownFBID = 555555
	source.ownIGID = "123456"
	source.mu.Unlock()

	rawState := sampleReconnectionState(t, time.Now(), "123456", "987654", "555555")
	if err := source.handleEvent(&slidetypes.ReconnectionStateUpdate{State: rawState}); err != nil {
		t.Fatalf("handleEvent(ReconnectionStateUpdate): %v", err)
	}
	seqTS := time.UnixMilli(1_730_000_000_123)
	if err := source.handleEvent(&slidetypes.SeqIDUpdate{SeqID: 9001, Timestamp: seqTS}); err != nil {
		t.Fatalf("handleEvent(SeqIDUpdate): %v", err)
	}

	if len(events) != 2 {
		t.Fatalf("emitted %d events, want 2: %+v", len(events), events)
	}
	if events[0].Type != "sync.state" {
		t.Errorf("events[0].Type = %q, want sync.state", events[0].Type)
	}
	encodedEvent, err := json.Marshal(events[0])
	if err != nil {
		t.Fatalf("marshal event: %v", err)
	}
	if strings.Contains(string(encodedEvent), "secret-lsd-token-xyz") {
		t.Errorf("sync.state event leaked bootstrap token: %s", encodedEvent)
	}
	if events[1].Type != "seq_id" || events[1].SeqID != 9001 || events[1].TimestampMS != 1_730_000_000_123 {
		t.Errorf("events[1] = %+v, want seq_id=9001 ts=1730000000123", events[1])
	}

	exported, err := source.ExportSyncState()
	if err != nil {
		t.Fatalf("ExportSyncState: %v", err)
	}

	resumed := testCookies(t, "123456")
	if err := resumed.LoadSyncState(exported); err != nil {
		t.Fatalf("LoadSyncState: %v", err)
	}

	if !resumed.inner.HasSeqID() {
		t.Fatal("resumed client did not restore seq_id")
	}
	if resumed.ownFBID != 555555 {
		t.Errorf("resumed.ownFBID = %d, want 555555", resumed.ownFBID)
	}
	if resumed.ownIGID != "123456" {
		t.Errorf("resumed.ownIGID = %q, want 123456", resumed.ownIGID)
	}
	// Fresh state + seq_id must satisfy bootstrapForWatch without any network call.
	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	if err := resumed.bootstrapForWatch(ctx); err != nil {
		t.Errorf("bootstrapForWatch with fresh resumed state returned error: %v", err)
	}
}

func TestLoadSyncStateKeepsSeqIDWhenReconnectionStateExpired(t *testing.T) {
	expiredState := sampleReconnectionState(t, time.Now().Add(-48*time.Hour), "123456", "987654", "555555")
	blob, err := json.Marshal(SyncState{
		Version:           syncStateVersion,
		SeqID:             4242,
		SeqIDTSMS:         1_730_000_000_000,
		OwnFBID:           555555,
		OwnIGID:           "123456",
		ReconnectionState: expiredState,
	})
	if err != nil {
		t.Fatalf("marshal: %v", err)
	}

	client := testCookies(t, "123456")
	if err := client.LoadSyncState(blob); err != nil {
		t.Fatalf("LoadSyncState with expired configs but valid seq_id failed: %v", err)
	}
	if !client.inner.HasSeqID() {
		t.Fatal("expected seq_id to be preserved when cached configs are expired")
	}
	if client.bootstrapped {
		t.Error("client.bootstrapped = true, want false so Watch reloads index")
	}
	if client.loadedFromCache {
		t.Error("client.loadedFromCache = true, want false")
	}
}

func TestLoadSyncStateValidation(t *testing.T) {
	freshState := sampleReconnectionState(t, time.Now(), "123456", "987654", "555555")

	t.Run("rejects account mismatch", func(t *testing.T) {
		blob, _ := json.Marshal(SyncState{
			Version:           syncStateVersion,
			SeqID:             42,
			OwnIGID:           "123456",
			ReconnectionState: freshState,
		})
		otherAccount := testCookies(t, "999999")
		if err := otherAccount.LoadSyncState(blob); err == nil {
			t.Fatal("expected error for mismatched ds_user_id")
		}
		if otherAccount.inner.HasSeqID() {
			t.Error("mismatched account should not set seq_id")
		}
	})

	t.Run("rejects null configs without panicking", func(t *testing.T) {
		blob, _ := json.Marshal(SyncState{
			Version:           syncStateVersion,
			ReconnectionState: json.RawMessage(`{"Configs":null}`),
		})
		client := testCookies(t, "123456")
		if err := client.LoadSyncState(blob); err == nil {
			t.Fatal("expected error for null configs with no seq_id")
		}
	})

	t.Run("rejects wrong version and empty payload", func(t *testing.T) {
		client := testCookies(t, "123456")
		if err := client.LoadSyncState([]byte(`{"version":99,"seq_id":1}`)); err == nil {
			t.Error("expected error for unsupported version")
		}
		if err := client.LoadSyncState([]byte(`{"version":1}`)); err == nil {
			t.Error("expected error for empty sync state")
		}
	})
}

func TestHandleEventResnapshotClearsSyncState(t *testing.T) {
	var events []Event
	client := testClientWithEvents(t, "123456", func(event Event) {
		events = append(events, event)
	})
	freshState := sampleReconnectionState(t, time.Now(), "123456", "987654", "555555")
	blob, _ := json.Marshal(SyncState{
		Version:           syncStateVersion,
		SeqID:             77,
		SeqIDTSMS:         1_730_000_000_000,
		OwnFBID:           555555,
		OwnIGID:           "123456",
		ReconnectionState: freshState,
	})
	if err := client.LoadSyncState(blob); err != nil {
		t.Fatalf("LoadSyncState: %v", err)
	}

	if err := client.handleEvent(&slidetypes.ResnapshotRequired{}); err != nil {
		t.Fatalf("handleEvent(ResnapshotRequired): %v", err)
	}
	if client.seqID != 0 {
		t.Errorf("seqID = %d, want 0", client.seqID)
	}
	if client.bootstrapped {
		t.Error("bootstrapped = true, want false")
	}
	if len(events) != 1 || events[0].Type != "resnapshot" {
		t.Errorf("events = %+v, want single resnapshot", events)
	}
}

func TestHandleEventCachedStateBreaksConnectAfterRepeatedFailures(t *testing.T) {
	client := testCookies(t, "123456")
	freshState := sampleReconnectionState(t, time.Now(), "123456", "987654", "555555")
	blob, _ := json.Marshal(SyncState{
		Version:           syncStateVersion,
		SeqID:             88,
		OwnIGID:           "123456",
		ReconnectionState: freshState,
	})
	if err := client.LoadSyncState(blob); err != nil {
		t.Fatalf("LoadSyncState: %v", err)
	}

	if err := client.handleEvent(&slidetypes.Disconnected{Error: errors.New("eof"), FailureCount: 1}); err != nil {
		t.Fatalf("FailureCount=1 returned error %v, want nil", err)
	}
	if err := client.handleEvent(&slidetypes.Disconnected{Error: errors.New("eof"), FailureCount: 2}); err == nil {
		t.Fatal("FailureCount=2 with unverified cached state returned nil, want bailout error")
	}
	if client.bootstrapped || client.loadedFromCache {
		t.Error("cached state flags were not cleared after bailout")
	}

	// After a successful Connected event, repeated Disconnected events must not trigger cached-state bailout.
	if err := client.LoadSyncState(blob); err != nil {
		t.Fatalf("LoadSyncState: %v", err)
	}
	if err := client.handleEvent(&slidetypes.Connected{SubscribedSeqID: 88}); err != nil {
		t.Fatalf("handleEvent(Connected): %v", err)
	}
	if err := client.handleEvent(&slidetypes.Disconnected{Error: errors.New("eof"), FailureCount: 5}); err != nil {
		t.Errorf("FailureCount=5 after Connected returned error %v, want nil", err)
	}
}
