package igcore

import (
	"context"
	"encoding/json"
	"net/http"
	"strings"
	"testing"
)

func TestTranscribeAudioSendsMediaIDAndReturnsText(t *testing.T) {
	client := newProfileTestClient(t)
	client.inner.GetHTTP().SetTransportOverride(notesRoundTrip(func(request *http.Request) (*http.Response, error) {
		form := notesFormVariables(t, request)
		if got := form.Get("doc_id"); got != "35263279109985185" {
			t.Errorf("doc_id = %q, want 35263279109985185", got)
		}
		if got := form.Get("fb_api_req_friendly_name"); got != "IGDAudioTranscriptionButtonOffMsysMutation" {
			t.Errorf("friendly name = %q, want IGDAudioTranscriptionButtonOffMsysMutation", got)
		}
		var variables struct {
			Input struct {
				MediaID string `json:"media_id"`
			} `json:"input"`
		}
		if err := json.Unmarshal([]byte(form.Get("variables")), &variables); err != nil {
			t.Fatalf("variables %q does not parse: %v", form.Get("variables"), err)
		}
		if got := variables.Input.MediaID; got != "1034614268988314" {
			t.Errorf("media_id = %q, want 1034614268988314", got)
		}
		return notesJSONResponse(`{"data":{"xig_media_message_transcription":{"edges":[{"node":"hello transcript world"}]}}}`), nil
	}))

	result, err := client.TranscribeAudio(context.Background(), "1034614268988314")
	if err != nil {
		t.Fatalf("TranscribeAudio: %v", err)
	}
	if result.ProtocolVersion != ProtocolVersion {
		t.Errorf("protocol_version = %q, want %q", result.ProtocolVersion, ProtocolVersion)
	}
	if result.AttachmentFBID != "1034614268988314" {
		t.Errorf("attachment_fbid = %q, want 1034614268988314", result.AttachmentFBID)
	}
	if result.Text != "hello transcript world" {
		t.Errorf("text = %q, want hello transcript world", result.Text)
	}
}

func TestTranscribeAudioRejectsBlankFBID(t *testing.T) {
	client := newProfileTestClient(t)
	calls := 0
	client.inner.GetHTTP().SetTransportOverride(notesRoundTrip(func(request *http.Request) (*http.Response, error) {
		calls++
		return notesJSONResponse(`{}`), nil
	}))

	if _, err := client.TranscribeAudio(context.Background(), "  "); err == nil ||
		!strings.Contains(err.Error(), "attachment FBID is required") {
		t.Errorf("blank FBID error = %v, want attachment FBID required error", err)
	}
	if calls != 0 {
		t.Errorf("transport calls = %d, want 0 for a blank FBID", calls)
	}
}

func TestTranscribeAudioRejectsEmptyTranscription(t *testing.T) {
	client := newProfileTestClient(t)
	client.inner.GetHTTP().SetTransportOverride(notesRoundTrip(func(request *http.Request) (*http.Response, error) {
		return notesJSONResponse(`{"data":{"xig_media_message_transcription":{"edges":[]}}}`), nil
	}))

	if _, err := client.TranscribeAudio(context.Background(), "1034614268988314"); err == nil ||
		!strings.Contains(err.Error(), "empty transcription") {
		t.Errorf("empty edges error = %v, want empty transcription error", err)
	}
}
