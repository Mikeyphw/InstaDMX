package igcore

import (
	"context"
	"encoding/json"
	"strings"
	"testing"
	"time"

	"go.mau.fi/mautrix-meta/pkg/instameow"
	"go.mau.fi/mautrix-meta/pkg/instameow/slidetypes"
	"go.mau.fi/util/jsontime"
)

func TestForwardIncomingMessageNormalization(t *testing.T) {
	ts := jsontime.UnixMilliString{Time: time.UnixMilli(1_700_000_000_000)}
	forwarded := &slidetypes.Message{
		MessageID:      "mid.$fwd1",
		SenderFBID:     222,
		TimestampMS:    ts,
		TextBody:       "forwarded text",
		IGDIsForwarded: true,
	}
	normal := &slidetypes.Message{
		MessageID:      "mid.$norm1",
		SenderFBID:     222,
		TimestampMS:    ts,
		TextBody:       "regular text",
		IGDIsForwarded: false,
	}

	fwdView := newMessageView(forwarded, 111, nil)
	if !fwdView.IsForwarded {
		t.Fatal("fwdView.IsForwarded = false, want true")
	}
	fwdJSON, err := json.Marshal(fwdView)
	if err != nil {
		t.Fatalf("marshal fwdView: %v", err)
	}
	if !strings.Contains(string(fwdJSON), `"is_forwarded":true`) {
		t.Errorf("fwdView JSON = %s, want is_forwarded:true", fwdJSON)
	}

	normView := newMessageView(normal, 111, nil)
	if normView.IsForwarded {
		t.Fatal("normView.IsForwarded = true, want false")
	}
	normJSON, err := json.Marshal(normView)
	if err != nil {
		t.Fatalf("marshal normView: %v", err)
	}
	if strings.Contains(string(normJSON), `"is_forwarded"`) {
		t.Errorf("normView JSON = %s, want is_forwarded omitted when false", normJSON)
	}
}

func TestForwardBuildSendTextRequest(t *testing.T) {
	longID := "340282366841710300949128114477174642796"

	req, err := buildSendTextRequestWithForward("123456", "hello", "", "otid-1", nil, &ForwardInfo{
		SourceThreadID: "  " + longID + "  ",
		FromOwnMessage: true,
	})
	if err != nil {
		t.Fatalf("buildSendTextRequestWithForward: %v", err)
	}
	if req.ForwardedFromThreadID == nil || *req.ForwardedFromThreadID != longID {
		t.Fatalf("forwarded_from_thread_id = %v, want %q", req.ForwardedFromThreadID, longID)
	}
	if req.IsForwardedFromOwnMessage == nil || !*req.IsForwardedFromOwnMessage {
		t.Fatalf("is_forwarded_from_own_message = %v, want true", req.IsForwardedFromOwnMessage)
	}

	res := newSendResult("123456", req, slidetypes.SentMessage{MessageID: "mid.$1"})
	if !res.IsForwarded {
		t.Error("SendResult.IsForwarded = false, want true")
	}

	fromOther, err := buildSendTextRequestWithForward("123456", "hello", "", "otid-2", nil, &ForwardInfo{
		SourceThreadID: longID,
		FromOwnMessage: false,
	})
	if err != nil {
		t.Fatalf("buildSendTextRequestWithForward(fromOther): %v", err)
	}
	if fromOther.IsForwardedFromOwnMessage == nil || *fromOther.IsForwardedFromOwnMessage {
		t.Fatalf("is_forwarded_from_own_message = %v, want false", fromOther.IsForwardedFromOwnMessage)
	}

	plain, err := buildSendTextRequestWithForward("123456", "hello", "", "otid-3", nil, nil)
	if err != nil {
		t.Fatalf("buildSendTextRequestWithForward(nil): %v", err)
	}
	if plain.ForwardedFromThreadID != nil || plain.IsForwardedFromOwnMessage != nil {
		t.Errorf("plain request has forward fields: thread=%v own=%v", plain.ForwardedFromThreadID, plain.IsForwardedFromOwnMessage)
	}
	plainRes := newSendResult("123456", plain, slidetypes.SentMessage{MessageID: "mid.$2"})
	if plainRes.IsForwarded {
		t.Error("plain SendResult.IsForwarded = true, want false")
	}

	if _, err := buildSendTextRequestWithForward("123456", "hello", "", "otid-4", nil, &ForwardInfo{SourceThreadID: "   "}); err == nil {
		t.Error("blank SourceThreadID accepted, want error")
	}
}

func TestForwardBuildSendMediaRequest(t *testing.T) {
	longID := "340282366841710300949128114477174642796"

	req, err := buildSendMediaRequestWithForward("123456", "att-1", "", "otid-1", &ForwardInfo{
		SourceThreadID: longID,
		FromOwnMessage: false,
	})
	if err != nil {
		t.Fatalf("buildSendMediaRequestWithForward: %v", err)
	}
	if req.ForwardedFromThreadID == nil || *req.ForwardedFromThreadID != longID {
		t.Fatalf("forwarded_from_thread_id = %v, want %q", req.ForwardedFromThreadID, longID)
	}
	if req.IsForwardedFromOwnMessage == nil || *req.IsForwardedFromOwnMessage {
		t.Fatalf("is_forwarded_from_own_message = %v, want false", req.IsForwardedFromOwnMessage)
	}

	ownReq, err := buildSendMediaRequestWithForward("123456", "att-2", "", "otid-2", &ForwardInfo{
		SourceThreadID: longID,
		FromOwnMessage: true,
	})
	if err != nil {
		t.Fatalf("buildSendMediaRequestWithForward(own): %v", err)
	}
	if ownReq.IsForwardedFromOwnMessage == nil || !*ownReq.IsForwardedFromOwnMessage {
		t.Fatalf("is_forwarded_from_own_message = %v, want true", ownReq.IsForwardedFromOwnMessage)
	}

	plain, err := buildSendMediaRequestWithForward("123456", "att-3", "", "otid-3", nil)
	if err != nil {
		t.Fatalf("buildSendMediaRequestWithForward(nil): %v", err)
	}
	if plain.ForwardedFromThreadID != nil || plain.IsForwardedFromOwnMessage != nil {
		t.Errorf("plain media request has forward fields: thread=%v own=%v", plain.ForwardedFromThreadID, plain.IsForwardedFromOwnMessage)
	}

	if _, err := buildSendMediaRequestWithForward("123456", "att-4", "", "otid-4", &ForwardInfo{SourceThreadID: ""}); err == nil {
		t.Error("blank SourceThreadID accepted for media, want error")
	}

	client := &Client{inner: &instameow.Client{}}
	path := writeTestPNG(t)
	if _, err := client.SendMediaFileForwarded(context.Background(), "123456", path, "photo.png", "image/png", "", "otid-5", &ForwardInfo{SourceThreadID: " "}); err == nil {
		t.Error("SendMediaFileForwarded accepted blank SourceThreadID, want error")
	}
}
