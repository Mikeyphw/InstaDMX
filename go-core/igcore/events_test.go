package igcore

import (
	"encoding/json"
	"strings"
	"testing"
	"time"

	"go.mau.fi/mautrix-meta/pkg/instameow/slidetypes"
	"go.mau.fi/util/jsontime"
)

func newEventCapture() (*Client, *[]Event) {
	var events []Event
	client := &Client{
		ownFBID: 111,
		onEvent: func(event Event) {
			events = append(events, event)
		},
	}
	return client, &events
}

func textMessage(id string, sender int64, body string) *slidetypes.Message {
	return &slidetypes.Message{
		MessageID:   id,
		SenderFBID:  sender,
		ThreadFBID:  "thread-1",
		TimestampMS: jsontime.UnixMilliString{Time: time.UnixMilli(1_700_000_000_000)},
		Content: slidetypes.MessageContentWrapper{
			TypeName: "SlideMessageText",
			Content:  &slidetypes.MessageContentText{TextBody: body},
		},
	}
}

func TestHandleEventReconnectionStateEmitsTokenFreeSignal(t *testing.T) {
	client, events := newEventCapture()
	client.handleEvent(&slidetypes.ReconnectionStateUpdate{State: []byte(`{"tokens":"secret"}`)})
	if len(*events) != 1 || (*events)[0].Type != "sync.state" {
		t.Fatalf("events = %+v, want single sync.state signal", *events)
	}
	encoded, err := json.Marshal((*events)[0])
	if err != nil {
		t.Fatalf("marshal event: %v", err)
	}
	if strings.Contains(string(encoded), "secret") {
		t.Errorf("sync.state event leaked reconnection token: %s", encoded)
	}
}

func TestHandleEventConnectedAndDisconnected(t *testing.T) {
	client, events := newEventCapture()
	client.handleEvent(&slidetypes.Connected{SubscribedSeqID: 42, LatestSeqID: 50})
	client.handleEvent(&slidetypes.Disconnected{Error: errTest, FailureCount: 3})

	if len(*events) != 2 {
		t.Fatalf("emitted %d events, want 2", len(*events))
	}
	if (*events)[0].Type != "connected" || (*events)[0].SeqID != 42 {
		t.Errorf("connected event = %+v", (*events)[0])
	}
	if (*events)[1].Type != "disconnected" || (*events)[1].FailureCount != 3 || (*events)[1].Error != "test error" {
		t.Errorf("disconnected event = %+v", (*events)[1])
	}
}

func TestHandleDeltaNewMessage(t *testing.T) {
	client, events := newEventCapture()
	client.handleEvent(&slidetypes.Delta{
		TypeName:   "SlideUQPPNewMessage",
		ThreadIGID: "thread-1",
		UQSeqID:    42,
		Data: &slidetypes.NewMessageEvent{
			Message: textMessage("message-1", 222, "hello"),
		},
	})

	if len(*events) != 1 {
		t.Fatalf("emitted %d events, want 1", len(*events))
	}
	event := (*events)[0]
	if event.Type != "message.new" || event.ThreadID != "thread-1" || event.SeqID != 42 {
		t.Errorf("event = %+v", event)
	}
	if event.Message == nil {
		t.Fatal("message payload is nil")
	}
	if event.Message.ID != "message-1" || event.Message.Text != "hello" || event.Message.SenderFBID != 222 {
		t.Errorf("message = %+v", event.Message)
	}
	if event.Message.IsFromViewer {
		t.Error("other sender marked as viewer")
	}
	if event.TimestampMS != 1_700_000_000_000 {
		t.Errorf("timestamp = %d", event.TimestampMS)
	}
}

func TestHandleDeltaViewerMessage(t *testing.T) {
	client, events := newEventCapture()
	client.handleEvent(&slidetypes.Delta{
		TypeName:   "SlideUQPPNewMessage",
		ThreadIGID: "thread-1",
		Data: &slidetypes.NewMessageEvent{
			Message: textMessage("message-1", 111, "mine"),
		},
	})

	if len(*events) != 1 || (*events)[0].Message == nil {
		t.Fatalf("events = %+v", *events)
	}
	if !(*events)[0].Message.IsFromViewer {
		t.Error("viewer message not marked as from viewer")
	}
}

func TestHandleDeltaReactionAndDelete(t *testing.T) {
	client, events := newEventCapture()
	client.handleEvent(&slidetypes.Delta{
		TypeName:   "SlideUQPPCreateReaction",
		ThreadIGID: "thread-1",
		Data: &slidetypes.CreateReactionEvent{
			MessageID: "message-1",
			Reaction: slidetypes.Reaction{
				Reaction:   "❤",
				SenderFBID: 222,
			},
		},
	})
	client.handleEvent(&slidetypes.Delta{
		TypeName:   "SlideUQPPDeleteMessage",
		ThreadIGID: "thread-1",
		Data:       &slidetypes.DeleteMessageEvent{MessageID: "message-2"},
	})

	if len(*events) != 2 {
		t.Fatalf("emitted %d events, want 2", len(*events))
	}
	if (*events)[0].Type != "reaction.add" || (*events)[0].Reaction != "❤" || (*events)[0].Message.ID != "message-1" {
		t.Errorf("reaction event = %+v", (*events)[0])
	}
	if (*events)[0].ParticipantFBID != 222 || (*events)[0].FromViewer {
		t.Errorf("reaction sender = %+v", (*events)[0])
	}
	if (*events)[1].Type != "message.delete" || (*events)[1].Message.ID != "message-2" {
		t.Errorf("delete event = %+v", (*events)[1])
	}
}

func TestHandleDeltaViewerReactionRemove(t *testing.T) {
	client, events := newEventCapture()
	client.handleEvent(&slidetypes.Delta{
		TypeName:   "SlideUQPPDeleteReaction",
		ThreadIGID: "thread-1",
		Data: &slidetypes.DeleteReactionEvent{
			MessageID: "message-1",
			Reaction:  slidetypes.Reaction{Reaction: "👍", SenderFBID: 111},
		},
	})

	if len(*events) != 1 {
		t.Fatalf("emitted %d events, want 1", len(*events))
	}
	event := (*events)[0]
	if event.Type != "reaction.remove" || event.Reaction != "👍" || event.Message.ID != "message-1" {
		t.Errorf("reaction event = %+v", event)
	}
	if event.ParticipantFBID != 111 || !event.FromViewer {
		t.Errorf("viewer reaction attribution = %+v", event)
	}
}

func TestHandleDeltaEditAndReadReceipt(t *testing.T) {
	client, events := newEventCapture()
	edit := &slidetypes.EditMessageEvent{MessageID: "message-1", TextBody: "edited"}
	edit.SlideEditHistoryEntry.TimestampMS = jsontime.UnixMilliString{Time: time.UnixMilli(1_700_000_001_000)}
	client.handleEvent(&slidetypes.Delta{
		TypeName:   "SlideUQPPEditMessage",
		ThreadIGID: "thread-1",
		Data:       edit,
	})
	client.handleEvent(&slidetypes.Delta{
		TypeName:   "SlideUQPPReadReceipt",
		ThreadIGID: "thread-1",
		Data: &slidetypes.ReadReceiptEvent{
			ReadReceipt: slidetypes.ReadReceipt{
				ParticipantFBID:      222,
				WatermarkTimestampMS: jsontime.UnixMilliString{Time: time.UnixMilli(1_700_000_002_000)},
			},
		},
	})

	if len(*events) != 2 {
		t.Fatalf("emitted %d events, want 2", len(*events))
	}
	if (*events)[0].Type != "message.edit" || (*events)[0].Message.Text != "edited" || (*events)[0].TimestampMS != 1_700_000_001_000 {
		t.Errorf("edit event = %+v", (*events)[0])
	}
	if (*events)[1].Type != "read.receipt" || (*events)[1].TimestampMS != 1_700_000_002_000 {
		t.Errorf("read receipt event = %+v", (*events)[1])
	}
	if (*events)[1].ParticipantFBID != 222 {
		t.Errorf("read receipt participant = %d, want 222", (*events)[1].ParticipantFBID)
	}
	if (*events)[1].FromViewer {
		t.Error("other participant's read receipt marked as from the viewer")
	}
}

func TestHandleDeltaReadReceiptFromViewer(t *testing.T) {
	client, events := newEventCapture()
	client.handleEvent(&slidetypes.Delta{
		TypeName:   "SlideUQPPReadReceipt",
		ThreadIGID: "thread-1",
		Data: &slidetypes.ReadReceiptEvent{
			ReadReceipt: slidetypes.ReadReceipt{
				ParticipantFBID:      111,
				WatermarkTimestampMS: jsontime.UnixMilliString{Time: time.UnixMilli(1_700_000_002_000)},
			},
		},
	})

	if len(*events) != 1 {
		t.Fatalf("emitted %d events, want 1", len(*events))
	}
	if !(*events)[0].FromViewer {
		t.Error("viewer's own read receipt not marked as from the viewer")
	}
}

func TestHandleDeltaUnknownAndIgnored(t *testing.T) {
	client, events := newEventCapture()
	client.handleEvent(&slidetypes.Delta{
		TypeName:   "SlideUQPPFutureMutation",
		ThreadIGID: "thread-1",
		Data:       slidetypes.UnknownEvent{"future": true},
	})
	client.handleEvent(&slidetypes.Delta{
		TypeName:   "SlideUQPPNoOpMutation",
		ThreadIGID: "thread-1",
		Data:       slidetypes.IgnoredEvent{"ignored": true},
	})

	if len(*events) != 1 {
		t.Fatalf("emitted %d events, want 1", len(*events))
	}
	if (*events)[0].Type != "unknown" || (*events)[0].RawType != "SlideUQPPFutureMutation" {
		t.Errorf("unknown event = %+v", (*events)[0])
	}
}

func TestHandleDeltaDegradedAIMessageSetsNeedsSync(t *testing.T) {
	client, events := newEventCapture()
	client.handleEvent(&slidetypes.Delta{
		TypeName:   "SlideUQPPNewMessage",
		ThreadIGID: "thread-ai",
		UQSeqID:    99,
		Data: &slidetypes.NewMessageEvent{
			Message: &slidetypes.Message{
				MessageID:     "mid.ai-1",
				SenderFBID:    222,
				ThreadFBID:    "thread-ai",
				ContentType:   "GEN_AI_RICH_RESPONSE_XMA",
				BotResponseID: "resp-1",
				IGDSnippet:    "Short preview",
				TimestampMS:   jsontime.UnixMilliString{Time: time.UnixMilli(1_700_000_000_001)},
				Content: slidetypes.MessageContentWrapper{
					TypeName: "SlideMessageXMAContent",
					Content: &slidetypes.MessageContentXMA{
						XMA: &slidetypes.XMAContent{
							Typename:        "SlideMessagePlaceholderXMA",
							TitleText:       "Message unavailable",
							CaptionBodyText: "Use the Instagram mobile app to view this message.",
						},
					},
				},
			},
		},
	})

	if len(*events) != 1 || (*events)[0].Message == nil {
		t.Fatalf("events = %+v, want 1 message event", *events)
	}
	msg := (*events)[0].Message
	if msg.Kind != "ai" || msg.Text != "Short preview" || !msg.NeedsSync {
		t.Errorf("message = %+v, want kind=ai text=%q needs_sync=true", msg, "Short preview")
	}
}

func TestHandleDeltaThreadNameAndImage(t *testing.T) {
	client, events := newEventCapture()
	ts := jsontime.UnixMilliString{Time: time.UnixMilli(1_700_000_003_000)}

	client.handleEvent(&slidetypes.Delta{
		TypeName:   "SlideUQPPThreadName",
		ThreadIGID: "group-1",
		UQSeqID:    103,
		Data: &slidetypes.UpdateThreadNameEvent{
			ThreadName: "Design crew",
			Message: &slidetypes.Message{
				MessageID:   "mid.name",
				SenderFBID:  222,
				ThreadFBID:  "group-1",
				TimestampMS: ts,
				Content: slidetypes.MessageContentWrapper{
					TypeName: "SlideMessageAdminText",
					Content:  &slidetypes.MessageContentText{TextBody: "Maya renamed the group."},
				},
			},
		},
	})

	image := &slidetypes.UpdateThreadImageEvent{
		Message: &slidetypes.Message{
			MessageID:   "mid.image",
			SenderFBID:  222,
			ThreadFBID:  "group-1",
			TimestampMS: ts,
			Content: slidetypes.MessageContentWrapper{
				TypeName: "SlideMessageAdminText",
				Content:  &slidetypes.MessageContentText{TextBody: "Maya changed the group photo."},
			},
		},
	}
	image.ThreadImage.URI = "https://cdn.example.invalid/group.jpg"
	client.handleEvent(&slidetypes.Delta{
		TypeName:   "SlideUQPPThreadImage",
		ThreadIGID: "group-1",
		UQSeqID:    104,
		Data:       image,
	})

	if len(*events) != 2 {
		t.Fatalf("emitted %d events, want 2", len(*events))
	}

	name := (*events)[0]
	if name.Type != "thread.name" || name.ThreadID != "group-1" || name.SeqID != 103 {
		t.Errorf("name event = %+v", name)
	}
	if name.ThreadTitle != "Design crew" || name.Message == nil || name.Message.ID != "mid.name" {
		t.Errorf("name payload = %+v", name)
	}
	if name.TimestampMS != 1_700_000_003_000 {
		t.Errorf("name timestamp = %d", name.TimestampMS)
	}

	imageEvent := (*events)[1]
	if imageEvent.Type != "thread.image" || imageEvent.ThreadID != "group-1" || imageEvent.SeqID != 104 {
		t.Errorf("image event = %+v", imageEvent)
	}
	if imageEvent.ThreadImageURL != "https://cdn.example.invalid/group.jpg" {
		t.Errorf("thread_image_url = %q", imageEvent.ThreadImageURL)
	}
	if imageEvent.Message == nil || imageEvent.Message.ID != "mid.image" {
		t.Errorf("image message = %+v", imageEvent.Message)
	}

	raw, err := json.Marshal(imageEvent)
	if err != nil {
		t.Fatalf("marshal image event: %v", err)
	}
	if !strings.Contains(string(raw), `"thread_image_url":"https://cdn.example.invalid/group.jpg"`) {
		t.Errorf("image event JSON = %s", raw)
	}
	if strings.Contains(string(raw), `"thread_image_url":""`) {
		t.Errorf("empty image URL serialized: %s", raw)
	}
}

func TestHandleDeltaMuteThread(t *testing.T) {
	client, events := newEventCapture()
	client.handleEvent(&slidetypes.Delta{
		TypeName:   "SlideUQPPChangeMuteSettings",
		ThreadIGID: "thread-1",
		UQSeqID:    201,
		Data:       &slidetypes.MuteThreadEvent{IsMutedNow: true},
	})
	client.handleEvent(&slidetypes.Delta{
		TypeName:   "SlideUQPPChangeMuteSettings",
		ThreadIGID: "thread-1",
		UQSeqID:    202,
		Data:       &slidetypes.MuteThreadEvent{IsMutedNow: false},
	})

	if len(*events) != 2 {
		t.Fatalf("emitted %d events, want 2", len(*events))
	}

	muted := (*events)[0]
	if muted.Type != "thread.mute" || muted.ThreadID != "thread-1" || muted.SeqID != 201 {
		t.Errorf("muted event = %+v", muted)
	}
	if muted.IsMuted == nil || !*muted.IsMuted {
		t.Errorf("muted.IsMuted = %v, want true", muted.IsMuted)
	}
	mutedJSON, err := json.Marshal(muted)
	if err != nil {
		t.Fatalf("marshal muted event: %v", err)
	}
	if !strings.Contains(string(mutedJSON), `"is_muted":true`) {
		t.Errorf("muted event JSON = %s", mutedJSON)
	}

	unmuted := (*events)[1]
	if unmuted.Type != "thread.mute" || unmuted.ThreadID != "thread-1" || unmuted.SeqID != 202 {
		t.Errorf("unmuted event = %+v", unmuted)
	}
	if unmuted.IsMuted == nil || *unmuted.IsMuted {
		t.Errorf("unmuted.IsMuted = %v, want false", unmuted.IsMuted)
	}
	unmutedJSON, err := json.Marshal(unmuted)
	if err != nil {
		t.Fatalf("marshal unmuted event: %v", err)
	}
	if !strings.Contains(string(unmutedJSON), `"is_muted":false`) {
		t.Errorf("unmuted event JSON = %s", unmutedJSON)
	}
}

func TestHandleDeltaPinThread(t *testing.T) {
	client, events := newEventCapture()
	client.handleEvent(&slidetypes.Delta{
		TypeName:   "SlideUQPPPinnedThread",
		ThreadIGID: "thread-1",
		UQSeqID:    301,
		Data:       &slidetypes.PinThreadEvent{IsPinned: true},
	})
	client.handleEvent(&slidetypes.Delta{
		TypeName:   "SlideUQPPPinnedThread",
		ThreadIGID: "thread-1",
		UQSeqID:    302,
		Data:       &slidetypes.PinThreadEvent{IsPinned: false},
	})

	if len(*events) != 2 {
		t.Fatalf("emitted %d events, want 2", len(*events))
	}

	pinned := (*events)[0]
	if pinned.Type != "thread.pin" || pinned.ThreadID != "thread-1" || pinned.SeqID != 301 {
		t.Errorf("pinned event = %+v", pinned)
	}
	if pinned.IsPinned == nil || !*pinned.IsPinned {
		t.Errorf("pinned.IsPinned = %v, want true", pinned.IsPinned)
	}
	pinnedJSON, err := json.Marshal(pinned)
	if err != nil {
		t.Fatalf("marshal pinned event: %v", err)
	}
	if !strings.Contains(string(pinnedJSON), `"is_pinned":true`) {
		t.Errorf("pinned event JSON = %s", pinnedJSON)
	}

	unpinned := (*events)[1]
	if unpinned.Type != "thread.pin" || unpinned.ThreadID != "thread-1" || unpinned.SeqID != 302 {
		t.Errorf("unpinned event = %+v", unpinned)
	}
	if unpinned.IsPinned == nil || *unpinned.IsPinned {
		t.Errorf("unpinned.IsPinned = %v, want false", unpinned.IsPinned)
	}
	unpinnedJSON, err := json.Marshal(unpinned)
	if err != nil {
		t.Fatalf("marshal unpinned event: %v", err)
	}
	if !strings.Contains(string(unpinnedJSON), `"is_pinned":false`) {
		t.Errorf("unpinned event JSON = %s", unpinnedJSON)
	}
}

func TestHandleDeltaDeleteThread(t *testing.T) {
	client, events := newEventCapture()
	client.handleEvent(&slidetypes.Delta{
		TypeName:   "SlideUQPPDeleteThread",
		ThreadIGID: "thread-1",
		UQSeqID:    401,
		Data:       &slidetypes.DeleteThreadEvent{},
	})

	if len(*events) != 1 {
		t.Fatalf("emitted %d events, want 1", len(*events))
	}

	deleted := (*events)[0]
	if deleted.Type != "thread.delete" || deleted.ThreadID != "thread-1" || deleted.SeqID != 401 || deleted.RawType != "SlideUQPPDeleteThread" {
		t.Errorf("deleted event = %+v", deleted)
	}
}

func TestHandleDeltaUpdateThreadFolder(t *testing.T) {
	client, events := newEventCapture()
	client.handleEvent(&slidetypes.Delta{
		TypeName:   "SlideUQPPUpdateThreadFolder",
		ThreadIGID: "thread-2",
		UQSeqID:    402,
		Data: &slidetypes.UpdateThreadFolderEvent{
			Folder:        "INBOX",
			IGInboxFolder: "PRIMARY",
		},
	})

	if len(*events) != 1 {
		t.Fatalf("emitted %d events, want 1", len(*events))
	}

	moved := (*events)[0]
	if moved.Type != "thread.folder" || moved.ThreadID != "thread-2" || moved.SeqID != 402 ||
		moved.RawType != "SlideUQPPUpdateThreadFolder" || moved.Folder != "INBOX" || moved.IGInboxFolder != "PRIMARY" {
		t.Errorf("folder event = %+v", moved)
	}
}

var errTest = testError("test error")

type testError string

func (e testError) Error() string { return string(e) }
