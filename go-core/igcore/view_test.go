package igcore

import (
	"encoding/json"
	"math/rand/v2"
	"strconv"
	"strings"
	"testing"
	"time"

	"go.mau.fi/mautrix-meta/pkg/instameow/slidetypes"
	"go.mau.fi/mautrix-meta/pkg/messagix/types"
	"go.mau.fi/util/jsontime"
)

func TestNewMailboxView(t *testing.T) {
	muted := true
	timestamp := jsontime.UnixMilliString{Time: time.UnixMilli(1_700_000_000_000)}

	viewer := &types.PolarisViewer{
		ID: "ig-viewer",
		Data: types.ViewerData{
			Username: "me",
			FullName: "Me",
			// The profile ID can differ from the internal EIMU ID (111) used
			// by participants and message senders.
			Fbid:            "999",
			ProfilePicURL:   "https://cdn.example.invalid/me-small.jpg",
			ProfilePicURLHd: "https://cdn.example.invalid/me.jpg",
		},
	}
	mailbox := &slidetypes.Mailbox{
		UQSeqID: 42,
		ThreadsByFolder: slidetypes.Edged[slidetypes.Node[slidetypes.WrappedThreadInfo]]{
			PageInfo: slidetypes.PageInfo{HasNextPage: true, EndCursor: "cursor"},
			Edges: []slidetypes.Node[slidetypes.WrappedThreadInfo]{
				{
					Node: slidetypes.WrappedThreadInfo{
						AsIGDirectThread: &slidetypes.ThreadInfo{
							ID:                      "short-id",
							ThreadFBID:              "thread-fbid",
							ThreadID:                "long-id",
							ThreadKey:               222,
							ThreadSubtype:           slidetypes.ThreadSubtypeDirect,
							LastActivityTimestampMS: timestamp,
							IsMuted:                 &muted,
							Users: []*slidetypes.User{
								{ID: "ig-other", InteropMessagingUserFBID: 222, Username: "other", FullName: "Other Person", ProfilePicURL: "https://cdn.example.invalid/other.jpg"},
								{ID: "ig-viewer", InteropMessagingUserFBID: 111, Username: "me", FullName: "Me", ProfilePicURL: "https://cdn.example.invalid/me.jpg"},
							},
						},
					},
				},
				{
					// Empty wrapper entries should be skipped, not panic.
					Node: slidetypes.WrappedThreadInfo{},
				},
			},
		},
	}

	view := newMailboxView(viewer, mailbox, 111, 0)

	if view.Viewer.Username != "me" || view.Viewer.FBID != 999 {
		t.Errorf("viewer = %+v, want username me and profile fbid 999", view.Viewer)
	}
	if view.Viewer.AvatarURL != "https://cdn.example.invalid/me.jpg" {
		t.Errorf("viewer avatar = %q, want the HD profile picture", view.Viewer.AvatarURL)
	}
	if view.SeqID != 42 {
		t.Errorf("seq_id = %d, want 42", view.SeqID)
	}
	if !view.HasNextPage || view.EndCursor != "cursor" {
		t.Errorf("page info = (%v, %q), want (true, cursor)", view.HasNextPage, view.EndCursor)
	}
	if len(view.Threads) != 1 {
		t.Fatalf("threads = %d, want 1", len(view.Threads))
	}

	thread := view.Threads[0]
	if thread.ID != "short-id" || thread.ThreadID != "long-id" || thread.ThreadFBID != "thread-fbid" {
		t.Errorf("thread IDs = %+v, unexpected", thread)
	}
	if thread.Title != "Other Person" {
		t.Errorf("title = %q, want %q", thread.Title, "Other Person")
	}
	if thread.LastActivityMS != 1_700_000_000_000 {
		t.Errorf("last_activity_ms = %d, want 1700000000000", thread.LastActivityMS)
	}
	if !thread.IsMuted {
		t.Error("is_muted = false, want true")
	}
	if thread.AvatarURL != "https://cdn.example.invalid/other.jpg" {
		t.Errorf("avatar_url = %q, want the other participant's picture", thread.AvatarURL)
	}
}

func TestNewMailboxViewLimit(t *testing.T) {
	mailbox := func(cursors ...string) *slidetypes.Mailbox {
		edges := make([]slidetypes.Node[slidetypes.WrappedThreadInfo], len(cursors))
		for index, cursor := range cursors {
			edges[index] = slidetypes.Node[slidetypes.WrappedThreadInfo]{
				Cursor: cursor,
				Node: slidetypes.WrappedThreadInfo{
					AsIGDirectThread: &slidetypes.ThreadInfo{ID: string(rune('a' + index))},
				},
			}
		}
		return &slidetypes.Mailbox{
			ThreadsByFolder: slidetypes.Edged[slidetypes.Node[slidetypes.WrappedThreadInfo]]{
				PageInfo: slidetypes.PageInfo{HasNextPage: true, EndCursor: "page-cursor"},
				Edges:    edges,
			},
		}
	}

	capped := newMailboxView(nil, mailbox("c1", "c2", "c3"), 111, 2)
	if len(capped.Threads) != 2 {
		t.Fatalf("threads = %d, want 2", len(capped.Threads))
	}
	if !capped.HasNextPage || capped.EndCursor != "c2" {
		t.Errorf(
			"page info = (%v, %q), want (true, c2) so the next page resumes after the last kept thread",
			capped.HasNextPage,
			capped.EndCursor,
		)
	}

	// Without an edge cursor the page must stay whole: resuming from the page
	// cursor would skip the dropped threads.
	uncapped := newMailboxView(nil, mailbox("", "", ""), 111, 2)
	if len(uncapped.Threads) != 3 {
		t.Errorf("threads = %d, want 3 when the page cannot be resumed mid-way", len(uncapped.Threads))
	}
	if uncapped.EndCursor != "page-cursor" {
		t.Errorf("end_cursor = %q, want the server cursor", uncapped.EndCursor)
	}

	whole := newMailboxView(nil, mailbox("c1", "c2"), 111, 5)
	if len(whole.Threads) != 2 || whole.EndCursor != "page-cursor" {
		t.Errorf("threads = %d, end_cursor = %q, want the whole page", len(whole.Threads), whole.EndCursor)
	}
}

func TestNewMailboxPageView(t *testing.T) {
	page := &slidetypes.MailboxPage{
		ThreadsByFolder: slidetypes.Edged[slidetypes.Node[slidetypes.WrappedThreadInfo]]{
			PageInfo: slidetypes.PageInfo{HasNextPage: false, EndCursor: "next-cursor"},
			Edges: []slidetypes.Node[slidetypes.WrappedThreadInfo]{
				{
					Node: slidetypes.WrappedThreadInfo{
						AsIGDirectThread: &slidetypes.ThreadInfo{ID: "older-thread"},
					},
				},
				{Node: slidetypes.WrappedThreadInfo{}},
			},
		},
	}

	view := newMailboxPageView(page, 111)
	if view.ProtocolVersion == "" {
		t.Error("protocol_version is empty")
	}
	if view.HasNextPage || view.EndCursor != "next-cursor" {
		t.Errorf("page info = (%v, %q), want (false, next-cursor)", view.HasNextPage, view.EndCursor)
	}
	if len(view.Threads) != 1 || view.Threads[0].ID != "older-thread" {
		t.Fatalf("threads = %+v, want only the older thread", view.Threads)
	}

	// The app ingests this JSON exactly like a mailbox, so the field names are
	// part of the contract.
	encoded, err := json.Marshal(view)
	if err != nil {
		t.Fatalf("marshal page: %v", err)
	}
	var decoded map[string]any
	if err := json.Unmarshal(encoded, &decoded); err != nil {
		t.Fatalf("unmarshal page: %v", err)
	}
	for _, key := range []string{"protocol_version", "has_next_page", "end_cursor", "threads"} {
		if _, ok := decoded[key]; !ok {
			t.Errorf("encoded page is missing %q", key)
		}
	}
}

func TestNewThreadDetailView(t *testing.T) {
	timestamp := jsontime.UnixMilliString{Time: time.UnixMilli(1_700_000_000_000)}
	textMessage := func(id string, sender int64, body string) *slidetypes.Message {
		return &slidetypes.Message{
			MessageID:   id,
			SenderFBID:  sender,
			TimestampMS: timestamp,
			Content: slidetypes.MessageContentWrapper{
				TypeName: "SlideMessageText",
				Content:  &slidetypes.MessageContentText{TextBody: body},
			},
		}
	}

	thread := &slidetypes.ThreadInfo{
		ID:          "short-id",
		ThreadTitle: "Test Thread",
		Users: []*slidetypes.User{
			{ID: "ig-other", InteropMessagingUserFBID: 222, FullName: "Other Person"},
		},
		Viewer: &slidetypes.User{ID: "ig-viewer", InteropMessagingUserFBID: 111, FullName: "Me"},
		SlideMessages: &slidetypes.SlideMessages{
			// Instagram returns newest first.
			Edges: []slidetypes.Node[*slidetypes.Message]{
				{Cursor: "c3", Node: textMessage("m3", 111, "third")},
				{Node: nil},
				{Cursor: "c2", Node: textMessage("m2", 222, "second")},
				{Cursor: "c1", Node: textMessage("m1", 222, "first")},
			},
			PageInfo: slidetypes.PageInfo{HasNextPage: true, EndCursor: "older-cursor"},
		},
	}

	view := newThreadDetailView(thread, 111, 2)
	if len(view.Messages) != 2 {
		t.Fatalf("messages = %d, want 2", len(view.Messages))
	}
	if view.Messages[0].ID != "m2" || view.Messages[0].Text != "second" {
		t.Errorf("first displayed message = %+v, want m2/second", view.Messages[0])
	}
	if view.Messages[1].ID != "m3" || view.Messages[1].Text != "third" {
		t.Errorf("second displayed message = %+v, want m3/third", view.Messages[1])
	}
	if !view.Messages[1].IsFromViewer {
		t.Error("m3 should be marked as from the viewer")
	}
	if view.Messages[0].SenderName != "Other Person" {
		t.Errorf("m2 sender = %q, want Other Person", view.Messages[0].SenderName)
	}
	if !view.HasMoreOlder {
		t.Error("has_more_older = false, want true")
	}
	if view.OldestCursor != "c2" {
		t.Errorf("oldest cursor = %q, want c2 (oldest displayed message)", view.OldestCursor)
	}
}

func TestNewThreadDetailViewReadReceipts(t *testing.T) {
	timestamp := func(milliseconds int64) jsontime.UnixMilliString {
		return jsontime.UnixMilliString{Time: time.UnixMilli(milliseconds)}
	}
	message := func(id string, sender, at int64) *slidetypes.Message {
		return &slidetypes.Message{
			MessageID:   id,
			SenderFBID:  sender,
			TimestampMS: timestamp(at),
		}
	}

	thread := &slidetypes.ThreadInfo{
		ID: "short-id",
		Users: []*slidetypes.User{
			{ID: "ig-other", InteropMessagingUserFBID: 222},
		},
		SlideMessages: &slidetypes.SlideMessages{
			Edges: []slidetypes.Node[*slidetypes.Message]{
				{Node: message("m3", 111, 3000)},
				{Node: message("m2", 222, 2000)},
				{Node: message("m1", 111, 1000)},
			},
		},
		SlideReadReceipts: []slidetypes.ReadReceipt{
			// The viewer's own watermark means the viewer read the thread; it
			// must not turn the viewer's sent messages into "seen".
			{ParticipantFBID: 111, WatermarkTimestampMS: timestamp(5000)},
			{ParticipantFBID: 222, WatermarkTimestampMS: timestamp(2000)},
			{ParticipantFBID: 0, WatermarkTimestampMS: timestamp(9000)},
			{ParticipantFBID: 333},
		},
	}

	view := newThreadDetailView(thread, 111, 20)
	if len(view.ReadReceipts) != 2 {
		t.Fatalf("read receipts = %d, want 2", len(view.ReadReceipts))
	}
	if view.ReadReceipts[0].ParticipantFBID != 111 || view.ReadReceipts[0].WatermarkMS != 5000 {
		t.Errorf("viewer receipt = %+v", view.ReadReceipts[0])
	}
	if !view.ReadReceipts[0].FromViewer {
		t.Error("viewer receipt should be marked as from the viewer")
	}
	if view.ReadReceipts[1].ParticipantFBID != 222 || view.ReadReceipts[1].WatermarkMS != 2000 {
		t.Errorf("other receipt = %+v", view.ReadReceipts[1])
	}
	if view.ReadReceipts[1].FromViewer {
		t.Error("other participant's receipt marked as from the viewer")
	}

	seen := make(map[string]bool, len(view.Messages))
	for _, message := range view.Messages {
		seen[message.ID] = message.Seen
	}
	if !seen["m1"] {
		t.Error("m1 should be seen: other participant read past 1000")
	}
	if seen["m2"] {
		t.Error("m2 is from the other participant and should never be seen")
	}
	if seen["m3"] {
		t.Error("m3 should not be seen: other participant only read to 2000")
	}
}

func TestApplyReadReceiptsIgnoresViewerOnly(t *testing.T) {
	messages := []MessageView{
		{ID: "m1", TimestampMS: 1000, IsFromViewer: true},
	}
	applyReadReceipts(messages, []ReadReceiptView{
		{ParticipantFBID: 111, WatermarkMS: 5000, FromViewer: true},
	})
	if messages[0].Seen {
		t.Error("viewer-only receipt produced a seen tick")
	}
}

func TestNormalizeMessagePageNil(t *testing.T) {
	messages, hasMoreOlder, oldestCursor := normalizeMessagePage(nil, 111, nil, 20)
	if len(messages) != 0 || hasMoreOlder || oldestCursor != "" {
		t.Errorf("normalizeMessagePage(nil) = (%d, %v, %q)", len(messages), hasMoreOlder, oldestCursor)
	}
}

func TestNewMessageViewMedia(t *testing.T) {
	message := textMessage("message-1", 222, "")
	message.Content = slidetypes.MessageContentWrapper{
		TypeName: "SlideMessageImageContent",
		Content: &slidetypes.MessageContentImage{
			Attachments: []*slidetypes.Attachment{
				{
					AttachmentFBID:           "fbid-1",
					AttachmentCDNURL:         "https://cdn.example/full.jpg",
					AttachmentCDNFallbackURL: "https://cdn.example/full-fallback.jpg",
					PreviewCDNURL:            "https://cdn.example/preview.jpg",
					PreviewCDNFallbackURL:    "https://cdn.example/preview-fallback.jpg",
					PreviewWidth:             640,
					PreviewHeight:            480,
				},
			},
		},
	}

	view := newMessageView(message, 111, nil)
	if view.Kind != "image" || view.MediaCount != 1 {
		t.Errorf("kind/media count = %q/%d", view.Kind, view.MediaCount)
	}
	if len(view.Media) != 1 {
		t.Fatalf("media = %d, want 1", len(view.Media))
	}
	media := view.Media[0]
	if media.Type != "image" || media.AttachmentFBID != "fbid-1" {
		t.Errorf("media identity = %+v", media)
	}
	if media.URL != "https://cdn.example/full.jpg" || media.FallbackURL != "https://cdn.example/full-fallback.jpg" {
		t.Errorf("media URLs = %+v", media)
	}
	if media.PreviewURL != "https://cdn.example/preview.jpg" || media.PreviewFallbackURL != "https://cdn.example/preview-fallback.jpg" {
		t.Errorf("preview URLs = %+v", media)
	}
	if media.Width != 640 || media.Height != 480 {
		t.Errorf("dimensions = %dx%d", media.Width, media.Height)
	}
}

func TestNewMessageViewViewOnceMedia(t *testing.T) {
	attachment := &slidetypes.Attachment{
		AttachmentFBID:   "fbid-1",
		AttachmentCDNURL: "https://cdn.example/full.jpg",
		PreviewCDNURL:    "https://cdn.example/preview.jpg",
	}
	ravenImage := func(mode slidetypes.RavenViewMode, attachment *slidetypes.Attachment) *slidetypes.Message {
		message := textMessage("message-1", 222, "")
		message.Content = slidetypes.MessageContentWrapper{
			TypeName: "SlideMessageRavenImageContent",
			Content: &slidetypes.MessageContentRavenImage{
				ViewMode:   mode,
				Attachment: attachment,
			},
		}
		return message
	}

	t.Run("hides the download URL", func(t *testing.T) {
		view := newMessageView(ravenImage(slidetypes.RavenViewModeViewOnce, attachment), 111, nil)
		if view.Kind != "image" || view.MediaCount != 1 || len(view.Media) != 1 {
			t.Fatalf("kind/media = %q/%d/%d, want image/1/1", view.Kind, view.MediaCount, len(view.Media))
		}
		media := view.Media[0]
		if media.Type != "image" || !media.ViewOnce || media.ViewMode != "viewed" {
			t.Errorf("media = %+v, want a viewed image notice", media)
		}
		if media.URL != "" || media.FallbackURL != "" ||
			media.PreviewURL != "" || media.PreviewFallbackURL != "" {
			t.Errorf("view-once media exposed a CDN URL: %+v", media)
		}
	})

	t.Run("keeps the notice when the attachment is missing", func(t *testing.T) {
		// Instagram omits the attachment until the media is opened in the
		// official app; the placeholder still has to reach the client.
		view := newMessageView(ravenImage(slidetypes.RavenViewModeViewOnce, nil), 111, nil)
		if len(view.Media) != 1 {
			t.Fatalf("media = %d, want 1 placeholder", len(view.Media))
		}
		if media := view.Media[0]; !media.ViewOnce || media.Type != "image" || media.ViewMode != "viewed" {
			t.Errorf("placeholder = %+v, want a viewed image notice", media)
		}
	})

	t.Run("marks replayable media", func(t *testing.T) {
		view := newMessageView(ravenImage(slidetypes.RavenViewModeViewTwice, attachment), 111, nil)
		if len(view.Media) != 1 {
			t.Fatalf("media = %d, want 1", len(view.Media))
		}
		if media := view.Media[0]; !media.ViewOnce || media.ViewMode != "replayed" || media.URL != "" {
			t.Errorf("media = %+v, want a replayable notice without a URL", media)
		}
	})

	t.Run("unknown policy is restricted even with a CDN URL", func(t *testing.T) {
		for _, mode := range []slidetypes.RavenViewMode{-1, 3, 99} {
			view := newMessageView(ravenImage(mode, attachment), 111, nil)
			if len(view.Media) != 1 || (!view.Media[0].ViewOnce || view.Media[0].ViewMode != "unknown") {
				t.Fatalf("mode %v: want restricted placeholder", mode)
			}
			m := view.Media[0]
			if m.URL != "" || m.FallbackURL != "" || m.PreviewURL != "" || m.PreviewFallbackURL != "" || m.AttachmentFBID != "" {
				t.Fatalf("unknown policy exposed attachment metadata: %+v", m)
			}
		}
	})

	t.Run("keeps keep-in-chat media", func(t *testing.T) {
		view := newMessageView(ravenImage(slidetypes.RavenViewModeKeepInChat, attachment), 111, nil)
		if len(view.Media) != 1 {
			t.Fatalf("media = %d, want 1", len(view.Media))
		}
		media := view.Media[0]
		if media.ViewOnce || media.ViewMode != "" {
			t.Errorf("media = %+v, want a permanent attachment", media)
		}
		if media.URL != "https://cdn.example/full.jpg" {
			t.Errorf("url = %q, want the CDN URL", media.URL)
		}
	})

	t.Run("marks view-once video", func(t *testing.T) {
		message := textMessage("message-1", 222, "")
		message.Content = slidetypes.MessageContentWrapper{
			TypeName: "SlideMessageRavenVideoContent",
			Content: &slidetypes.MessageContentRavenVideo{
				ViewMode:   slidetypes.RavenViewModeViewOnce,
				Attachment: attachment,
			},
		}
		view := newMessageView(message, 111, nil)
		if view.Kind != "video" || len(view.Media) != 1 {
			t.Fatalf("kind/media = %q/%d, want video/1", view.Kind, len(view.Media))
		}
		if media := view.Media[0]; !media.ViewOnce || media.Type != "video" || media.URL != "" {
			t.Errorf("media = %+v, want a view-once video notice", media)
		}
	})
}

func TestNewMessageViewAnimatedMedia(t *testing.T) {
	message := textMessage("message-1", 222, "")
	message.Content = slidetypes.MessageContentWrapper{
		TypeName: "SlideMessageAnimatedMediaContent",
		Content: &slidetypes.MessageContentAnimatedMedia{
			AnimatedMedia: []*slidetypes.AnimatedAttachment{
				{
					IsSticker:         true,
					AttachmentWebpURL: "https://cdn.example/sticker.webp",
					PreviewCDNURL:     "https://cdn.example/sticker-preview.jpg",
					PreviewWidth:      128,
					PreviewHeight:     128,
				},
			},
		},
	}

	view := newMessageView(message, 111, nil)
	if view.Kind != "sticker" || len(view.Media) != 1 {
		t.Fatalf("kind/media = %q/%d", view.Kind, len(view.Media))
	}
	if view.Media[0].Type != "sticker" || view.Media[0].URL != "https://cdn.example/sticker.webp" {
		t.Errorf("sticker media = %+v", view.Media[0])
	}
}

func TestNewMessageViewStickerContent(t *testing.T) {
	message := textMessage("message-1", 222, "")
	message.Content = slidetypes.MessageContentWrapper{
		TypeName: "SlideMessageStoreStickerContent",
		Content: &slidetypes.MessageContentSticker{
			AltText:       "A bunny sits in a dark corner",
			PreviewURL:    "https://cdn.example/sticker.webp",
			PreviewWidth:  300,
			PreviewHeight: 300,
		},
	}

	view := newMessageView(message, 111, nil)
	if view.Kind != "sticker" || len(view.Media) != 1 {
		t.Fatalf("kind/media = %q/%d, want sticker/1", view.Kind, len(view.Media))
	}
	if view.Text != "" {
		t.Errorf("text = %q, want empty: sticker alt text is not message text", view.Text)
	}
	media := view.Media[0]
	if media.Type != "sticker" || media.URL != "https://cdn.example/sticker.webp" {
		t.Errorf("sticker media = %+v", media)
	}
	if media.PreviewURL != media.URL || media.Width != 300 || media.Height != 300 {
		t.Errorf("sticker preview = %+v", media)
	}
	if media.AltText != "A bunny sits in a dark corner" {
		t.Errorf("sticker alt text = %q", media.AltText)
	}
}

func TestNewMessageViewStickerWithoutPreviewKeepsAltText(t *testing.T) {
	message := textMessage("message-1", 222, "")
	message.Content = slidetypes.MessageContentWrapper{
		TypeName: "SlideMessageStoreStickerContent",
		Content: &slidetypes.MessageContentSticker{
			AltText: "A bunny sits in a dark corner",
		},
	}

	view := newMessageView(message, 111, nil)
	if view.Kind != "sticker" || len(view.Media) != 0 {
		t.Fatalf("kind/media = %q/%d, want sticker/0", view.Kind, len(view.Media))
	}
	if view.Text != "A bunny sits in a dark corner" {
		t.Errorf("text = %q, want the alt text fallback", view.Text)
	}
}

func TestNewMessageViewReactions(t *testing.T) {
	message := textMessage("message-1", 222, "hello")
	message.Reactions = []*slidetypes.Reaction{
		{
			Reaction:            "❤",
			SenderFBID:          111,
			ReactionTimestampMS: jsontime.UnixMilliString{Time: time.UnixMilli(1_700_000_000_000)},
		},
		{
			Reaction:   "👍",
			SenderFBID: 222,
		},
	}

	view := newMessageView(message, 111, nil)
	if len(view.Reactions) != 2 {
		t.Fatalf("reactions = %d, want 2", len(view.Reactions))
	}
	if view.Reactions[0].Emoji != "❤" || view.Reactions[0].SenderFBID != 111 || view.Reactions[0].TimestampMS != 1_700_000_000_000 {
		t.Errorf("first reaction = %+v", view.Reactions[0])
	}
	if !view.Reactions[0].IsFromViewer {
		t.Errorf("viewer reaction not attributed: %+v", view.Reactions[0])
	}
	if view.Reactions[1].Emoji != "👍" || view.Reactions[1].SenderFBID != 222 {
		t.Errorf("second reaction = %+v", view.Reactions[1])
	}
	if view.Reactions[1].IsFromViewer {
		t.Errorf("other reaction marked as viewer: %+v", view.Reactions[1])
	}
}

func TestNewMessageViewReplySnapshot(t *testing.T) {
	quoted := textMessage("message-1", 222, "the original")
	quoted.Sender = &slidetypes.MessageSender{Name: "Jacob"}

	message := textMessage("message-2", 111, "my reply")
	message.RepliedToMessageID = "message-1"
	message.RepliedToMessage = quoted

	view := newMessageView(message, 111, nil)
	if view.RepliedToMessageID != "message-1" {
		t.Errorf("replied_to_message_id = %q, want message-1", view.RepliedToMessageID)
	}
	reply := view.RepliedToMessage
	if reply == nil {
		t.Fatal("replied_to_message = nil, want the quoted snapshot")
	}
	if reply.ID != "message-1" || reply.Kind != "text" || reply.Text != "the original" {
		t.Errorf("reply identity/content = %+v", reply)
	}
	if reply.SenderName != "Jacob" || reply.SenderFBID != 222 || reply.IsFromViewer {
		t.Errorf("reply sender = %+v", reply)
	}
}

func TestNewReplyViewViewerAndMedia(t *testing.T) {
	quoted := textMessage("message-1", 111, "")
	quoted.Content = slidetypes.MessageContentWrapper{
		TypeName: "SlideMessageImageContent",
		Content: &slidetypes.MessageContentImage{
			Attachments: []*slidetypes.Attachment{{AttachmentFBID: "fbid-1"}},
		},
	}

	reply := newReplyView(quoted, 111, nil)
	if reply == nil {
		t.Fatal("replied_to_message = nil, want the quoted snapshot")
	}
	if !reply.IsFromViewer || reply.Kind != "image" || reply.MediaCount != 1 || reply.Text != "" {
		t.Errorf("reply = %+v", reply)
	}
	if got := newReplyView(nil, 111, nil); got != nil {
		t.Errorf("nil message produced %+v", got)
	}
}

func TestDescribeMessageContent(t *testing.T) {
	musicSticker := &slidetypes.MessageContentMusicSticker{
		AttributionLink: "https://www.instagram.com/_u/demoartist",
		PreviewURL:      "https://cdn.example.invalid/artwork.jpg",
	}
	musicSticker.AudioTrack.Web30SPreviewDownloadURL = "https://cdn.example.invalid/preview.mp4"
	musicSticker.AudioTrack.Title = "Night Drive"
	musicSticker.AudioTrack.DisplayArtist = "Demo Artist"

	tests := []struct {
		name      string
		message   *slidetypes.Message
		wantKind  string
		wantText  string
		wantMedia int
	}{
		{
			name: "music sticker",
			message: &slidetypes.Message{
				Content: slidetypes.MessageContentWrapper{
					TypeName: "SlideMessageMusicStickerXMAContent",
					Content:  musicSticker,
				},
			},
			wantKind:  "music",
			wantMedia: 1,
		},
		{
			name: "text",
			message: &slidetypes.Message{
				Content: slidetypes.MessageContentWrapper{
					TypeName: "SlideMessageText",
					Content:  &slidetypes.MessageContentText{TextBody: "hello"},
				},
			},
			wantKind: "text",
			wantText: "hello",
		},
		{
			name: "admin text",
			message: &slidetypes.Message{
				Content: slidetypes.MessageContentWrapper{
					TypeName: "SlideMessageAdminText",
					Content: &slidetypes.MessageContentAdminText{
						TextFragments: []slidetypes.TextFragment{
							{Plaintext: "joined "},
							{Plaintext: "the chat"},
						},
					},
				},
			},
			wantKind: "admin",
			wantText: "joined the chat",
		},
		{
			name: "reaction action log",
			message: &slidetypes.Message{
				Content: slidetypes.MessageContentWrapper{
					TypeName: "SlideMessageAdminText",
					Content: &slidetypes.MessageContentAdminText{
						IsReactionActionLog: true,
						TextFragments: []slidetypes.TextFragment{
							{Plaintext: "Reacted ❤ to your message"},
						},
					},
				},
			},
			wantKind: "reaction-log",
			wantText: "Reacted ❤ to your message",
		},
		{
			name: "reaction log by content type",
			message: &slidetypes.Message{
				ContentType: "REACTION_LOG_XMAT",
				Content: slidetypes.MessageContentWrapper{
					TypeName: "SlideMessageAdminText",
					Content: &slidetypes.MessageContentAdminText{
						TextFragments: []slidetypes.TextFragment{
							{Plaintext: "Liked a message"},
						},
					},
				},
			},
			wantKind: "reaction-log",
			wantText: "Liked a message",
		},
		{
			name: "group created notice",
			message: &slidetypes.Message{
				ContentType: "GROUP_THREAD_CREATED_XMAT",
				Content: slidetypes.MessageContentWrapper{
					TypeName: "SlideMessageAdminText",
					Content: &slidetypes.MessageContentAdminText{
						TextFragments: []slidetypes.TextFragment{
							{Plaintext: "alice"},
							{Plaintext: " created the group chat."},
						},
					},
				},
			},
			wantKind: "admin-group",
			wantText: "alice created the group chat.",
		},
		{
			name: "one-way send notice",
			message: &slidetypes.Message{
				ContentType: "REACHABILITY_SETTINGS_ONE_WAY_SEND_XMAT",
				Content: slidetypes.MessageContentWrapper{
					TypeName: "SlideMessageAdminText",
					Content: &slidetypes.MessageContentAdminText{
						TextFragments: []slidetypes.TextFragment{
							{Plaintext: "This account can't receive your message."},
						},
					},
				},
			},
			wantKind: "admin-restricted",
			wantText: "This account can't receive your message.",
		},
		{
			name: "video call notice",
			message: &slidetypes.Message{
				ContentType: "IG_VIDEO_CALL_XMAT",
				Content: slidetypes.MessageContentWrapper{
					TypeName: "SlideMessageAdminText",
					Content: &slidetypes.MessageContentAdminText{
						TextFragments: []slidetypes.TextFragment{
							{Plaintext: "Video call ended"},
						},
					},
				},
			},
			wantKind: "call",
			wantText: "Video call ended",
		},
		{
			name: "unknown xmat stays generic",
			message: &slidetypes.Message{
				ContentType: "FUTURE_ACTIVITY_XMAT",
				Content: slidetypes.MessageContentWrapper{
					TypeName: "SlideMessageAdminText",
					Content: &slidetypes.MessageContentAdminText{
						TextFragments: []slidetypes.TextFragment{
							{Plaintext: "Something happened"},
						},
					},
				},
			},
			wantKind: "admin",
			wantText: "Something happened",
		},
		{
			name: "unobserved group subtype stays generic",
			message: &slidetypes.Message{
				ContentType: "GROUP_THREAD_RENAMED_XMAT",
				Content: slidetypes.MessageContentWrapper{
					TypeName: "SlideMessageAdminText",
					Content: &slidetypes.MessageContentAdminText{
						TextFragments: []slidetypes.TextFragment{
							{Plaintext: "alice changed the group name."},
						},
					},
				},
			},
			wantKind: "admin",
			wantText: "alice changed the group name.",
		},
		{
			name: "admin snippet fallback",
			message: &slidetypes.Message{
				IGDSnippet: "snippet",
				Content: slidetypes.MessageContentWrapper{
					TypeName: "SlideMessageAdminText",
					Content:  &slidetypes.MessageContentAdminText{},
				},
			},
			wantKind: "admin",
			wantText: "snippet",
		},
		{
			name: "image",
			message: &slidetypes.Message{
				Content: slidetypes.MessageContentWrapper{
					TypeName: "SlideMessageImageContent",
					Content: &slidetypes.MessageContentImage{
						Attachments: []*slidetypes.Attachment{{}, {}},
					},
				},
			},
			wantKind:  "image",
			wantMedia: 2,
		},
		{
			name: "ended live location",
			message: &slidetypes.Message{
				Content: slidetypes.MessageContentWrapper{
					TypeName: "SlideMessageXMAContent",
					Content: &slidetypes.MessageContentXMA{
						XMA: &slidetypes.XMAContent{
							Typename:     "SlideMessageStandardXMA",
							TitleText:    "Location expired",
							SubtitleText: "Maya Chen stopped sharing",
						},
					},
				},
			},
			wantKind: "location-ended",
			wantText: "Location expired",
		},
		{
			name: "unknown falls back to text body",
			message: &slidetypes.Message{
				TextBody: "fallback",
				Content: slidetypes.MessageContentWrapper{
					TypeName: "SlideMessageFutureContent",
					Content:  slidetypes.MessageContentUnknown{"future": true},
				},
			},
			wantKind: "unknown",
			wantText: "fallback",
		},
	}

	for _, test := range tests {
		t.Run(test.name, func(t *testing.T) {
			kind, text, media := describeMessageContent(test.message)
			if kind != test.wantKind || text != test.wantText || media != test.wantMedia {
				t.Errorf("describeMessageContent = (%q, %q, %d), want (%q, %q, %d)",
					kind, text, media, test.wantKind, test.wantText, test.wantMedia)
			}
		})
	}
}

func TestNewMessageViewKeepsContentType(t *testing.T) {
	tests := []struct {
		name    string
		message *slidetypes.Message
		want    string
	}{
		{
			name: "top-level admin subtype",
			message: &slidetypes.Message{
				ContentType: "GROUP_THREAD_CREATED_XMAT",
				Content: slidetypes.MessageContentWrapper{
					TypeName: "SlideMessageAdminText",
					Content:  &slidetypes.MessageContentAdminText{},
				},
			},
			want: "GROUP_THREAD_CREATED_XMAT",
		},
		{
			name: "content typename fallback",
			message: &slidetypes.Message{
				Content: slidetypes.MessageContentWrapper{
					TypeName: "SlideMessageText",
					Content:  &slidetypes.MessageContentText{TextBody: "hi"},
				},
			},
			want: "SlideMessageText",
		},
	}

	for _, test := range tests {
		t.Run(test.name, func(t *testing.T) {
			view := newMessageView(test.message, 111, nil)
			if view.ContentType != test.want {
				t.Errorf("content_type = %q, want %q", view.ContentType, test.want)
			}
		})
	}
}

func TestNewThreadViewKeepsGroupTitle(t *testing.T) {
	thread := &slidetypes.ThreadInfo{
		ID:            "group-id",
		ThreadTitle:   "Weekend plans",
		ThreadSubtype: slidetypes.ThreadSubtypeGroup,
		IsGroup:       true,
		Users: []*slidetypes.User{
			{ID: "ig-a", InteropMessagingUserFBID: 1, FullName: "Alice"},
			{ID: "ig-b", InteropMessagingUserFBID: 2, FullName: "Bob"},
		},
	}

	view := newThreadView(thread, 999)

	if view.Title != "Weekend plans" {
		t.Errorf("title = %q, want %q", view.Title, "Weekend plans")
	}
	if !view.IsGroup {
		t.Error("is_group = false, want true")
	}
	if len(view.Participants) != 2 {
		t.Errorf("participants = %d, want 2", len(view.Participants))
	}
}

func TestNewThreadViewExposesParticipantAvatars(t *testing.T) {
	thread := &slidetypes.ThreadInfo{
		ID:            "group-id",
		ThreadTitle:   "Weekend plans",
		ThreadSubtype: slidetypes.ThreadSubtypeGroup,
		IsGroup:       true,
		Users: []*slidetypes.User{
			{ID: "ig-me", InteropMessagingUserFBID: 999, FullName: "Me", ProfilePicURL: "https://cdn/me.jpg"},
			{ID: "ig-a", InteropMessagingUserFBID: 1, FullName: "Alice", ProfilePicURL: "https://cdn/a.jpg"},
			{ID: "ig-b", InteropMessagingUserFBID: 2, FullName: "Bob"},
		},
	}

	view := newThreadView(thread, 999)

	if view.AvatarURL != "" {
		t.Errorf("group avatar = %q, want empty without a custom image", view.AvatarURL)
	}
	if view.Participants[0].AvatarURL != "https://cdn/me.jpg" || !view.Participants[0].IsViewer {
		t.Errorf("viewer participant = %+v, want own avatar and is_viewer", view.Participants[0])
	}
	if view.Participants[1].AvatarURL != "https://cdn/a.jpg" || view.Participants[1].IsViewer {
		t.Errorf("other participant = %+v, want avatar and not is_viewer", view.Participants[1])
	}
}

func TestNewThreadViewGroupUsesCustomImage(t *testing.T) {
	thread := &slidetypes.ThreadInfo{
		ID:             "group-id",
		ThreadSubtype:  slidetypes.ThreadSubtypeGroup,
		IsGroup:        true,
		ThreadImageURL: "https://cdn/group.jpg",
	}

	view := newThreadView(thread, 999)

	if view.AvatarURL != "https://cdn/group.jpg" {
		t.Errorf("group avatar = %q, want the custom thread image", view.AvatarURL)
	}
}

func TestNewThreadViewDirectAvatarSkipsViewer(t *testing.T) {
	thread := &slidetypes.ThreadInfo{
		ID:            "dm-id",
		ThreadSubtype: slidetypes.ThreadSubtypeDirect,
		Users: []*slidetypes.User{
			{ID: "ig-other", InteropMessagingUserFBID: 222, FullName: "Other", ProfilePicURL: "https://cdn/other.jpg"},
			{ID: "ig-me", InteropMessagingUserFBID: 111, FullName: "Me", ProfilePicURL: "https://cdn/me.jpg"},
		},
	}

	view := newThreadView(thread, 111)

	if view.AvatarURL != "https://cdn/other.jpg" {
		t.Errorf("direct avatar = %q, want the other participant's picture", view.AvatarURL)
	}
	if view.Participants[1].IsViewer != true || view.Participants[0].IsViewer != false {
		t.Errorf("participants = %+v, want only fbid 111 marked as viewer", view.Participants)
	}
}

func TestNewThreadViewDirectAvatarWithoutViewerID(t *testing.T) {
	thread := &slidetypes.ThreadInfo{
		ID: "dm-id",
		Users: []*slidetypes.User{
			{ID: "ig-other", InteropMessagingUserFBID: 222, ProfilePicURL: "https://cdn/other.jpg"},
		},
	}

	view := newThreadView(thread, 0)

	if view.AvatarURL != "https://cdn/other.jpg" {
		t.Errorf("direct avatar = %q, want the only participant's picture", view.AvatarURL)
	}
	if view.Participants[0].IsViewer {
		t.Error("is_viewer = true without a known viewer FBID")
	}
}

func TestNewThreadViewExposesNicknames(t *testing.T) {
	timestamp := jsontime.UnixMilliString{Time: time.UnixMilli(1_700_000_123_000)}
	thread := &slidetypes.ThreadInfo{
		ID:            "group-id",
		ThreadTitle:   "Weekend plans",
		ThreadSubtype: slidetypes.ThreadSubtypeGroup,
		IsGroup:       true,
		Users: []*slidetypes.User{
			{ID: "ig-a", InteropMessagingUserFBID: 1, FullName: "Alice"},
			{ID: "ig-b", InteropMessagingUserFBID: 2, FullName: "Bob"},
			{ID: "ig-c", InteropMessagingUserFBID: 3, FullName: "Cara"},
		},
		Nicknames: []slidetypes.Nickname{
			{EIMUID: 1, Nickname: "Ali"},
			{IGID: "ig-b", Nickname: "Bobby"},
			{EIMUID: 3, Nickname: "  "},
		},
		SlideMessages: &slidetypes.SlideMessages{
			Edges: []slidetypes.Node[*slidetypes.Message]{
				{
					Node: &slidetypes.Message{
						MessageID:   "m1",
						SenderFBID:  1,
						TimestampMS: timestamp,
					},
				},
			},
		},
	}

	view := newThreadView(thread, 999)

	if view.Participants[0].Nickname != "Ali" {
		t.Errorf("nickname by FBID = %q, want Ali", view.Participants[0].Nickname)
	}
	if view.Participants[1].Nickname != "Bobby" {
		t.Errorf("nickname by IG ID = %q, want Bobby", view.Participants[1].Nickname)
	}
	if view.Participants[2].Nickname != "" {
		t.Errorf("blank nickname = %q, want empty", view.Participants[2].Nickname)
	}
	if view.Participants[0].Name != "Alice" || view.Participants[1].Name != "Bob" {
		t.Errorf("participants = %+v, want account names preserved", view.Participants)
	}

	detail := newThreadDetailView(thread, 999, 20)
	if detail.Messages[0].SenderName != "Ali" {
		t.Errorf("message sender = %q, want the chat nickname", detail.Messages[0].SenderName)
	}
}

func TestNewThreadViewUsesNicknamesInTitles(t *testing.T) {
	dm := &slidetypes.ThreadInfo{
		ID:          "dm-id",
		ThreadTitle: "Maya Chen",
		Users: []*slidetypes.User{
			{ID: "ig-me", InteropMessagingUserFBID: 999, FullName: "Alex"},
			{ID: "ig-maya", InteropMessagingUserFBID: 1, FullName: "Maya Chen"},
		},
		Nicknames: []slidetypes.Nickname{
			{EIMUID: 1, Nickname: "Maya"},
		},
	}
	if got := newThreadView(dm, 999).Title; got != "Maya" {
		t.Errorf("direct title = %q, want Maya", got)
	}

	unnamedGroup := &slidetypes.ThreadInfo{
		ID:      "group-id",
		IsGroup: true,
		Users: []*slidetypes.User{
			{ID: "ig-me", InteropMessagingUserFBID: 999, FullName: "Alex"},
			{ID: "ig-a", InteropMessagingUserFBID: 1, FullName: "Alice"},
			{ID: "ig-b", InteropMessagingUserFBID: 2, FullName: "Bob"},
		},
		Nicknames: []slidetypes.Nickname{
			{EIMUID: 1, Nickname: "Ali"},
			{IGID: "ig-b", Nickname: "Bobby"},
		},
	}
	if got := newThreadView(unnamedGroup, 999).Title; got != "Ali, Bobby" {
		t.Errorf("unnamed group title = %q, want Ali, Bobby", got)
	}
}

func TestNewThreadViewAddsLastMessagePreview(t *testing.T) {
	timestamp := jsontime.UnixMilliString{Time: time.UnixMilli(1_700_000_123_000)}
	thread := &slidetypes.ThreadInfo{
		ID:                      "dm-id",
		LastActivityTimestampMS: timestamp,
		Users: []*slidetypes.User{
			{ID: "ig-other", InteropMessagingUserFBID: 222, Username: "other", FullName: "Other Person"},
			{ID: "ig-me", InteropMessagingUserFBID: 111, FullName: "Me"},
		},
		SlideMessages: &slidetypes.SlideMessages{
			Edges: []slidetypes.Node[*slidetypes.Message]{
				{
					Node: &slidetypes.Message{
						MessageID:          "message-1",
						SenderFBID:         222,
						TimestampMS:        timestamp,
						Content:            slidetypes.MessageContentWrapper{Content: &slidetypes.MessageContentText{TextBody: "see you soon"}},
						OfflineThreadingID: "otid-1",
					},
				},
			},
		},
	}

	view := newThreadView(thread, 111)

	preview := view.LastMessage
	if preview == nil {
		t.Fatal("last_message = nil, want the inbox stub")
	}
	if preview.ID != "message-1" || preview.Text != "see you soon" || preview.Kind != "text" {
		t.Errorf("last_message = %+v, want message-1/text/see you soon", preview)
	}
	if preview.IsFromViewer {
		t.Error("is_from_viewer = true for the other participant's message")
	}
	if preview.SenderName != "Other Person" {
		t.Errorf("sender_name = %q, want the participant's full name", preview.SenderName)
	}
	if preview.TimestampMS != timestamp.UnixMilli() {
		t.Errorf("timestamp_ms = %d, want %d", preview.TimestampMS, timestamp.UnixMilli())
	}
}

func TestNewThreadViewPrefersNewestLastMessage(t *testing.T) {
	older := jsontime.UnixMilliString{Time: time.UnixMilli(1_700_000_000_000)}
	newer := jsontime.UnixMilliString{Time: time.UnixMilli(1_700_000_500_000)}
	thread := &slidetypes.ThreadInfo{
		ID: "dm-id",
		SlideMessages: &slidetypes.SlideMessages{
			Edges: []slidetypes.Node[*slidetypes.Message]{
				{Node: &slidetypes.Message{MessageID: "old", SenderFBID: 111, TimestampMS: older}},
				{Node: &slidetypes.Message{MessageID: "new", SenderFBID: 111, TimestampMS: newer, IGDSnippet: "latest"}},
			},
		},
	}

	view := newThreadView(thread, 111)

	if view.LastMessage == nil || view.LastMessage.ID != "new" {
		t.Fatalf("last_message = %+v, want the newest edge", view.LastMessage)
	}
	if !view.LastMessage.IsFromViewer {
		t.Error("is_from_viewer = false for the viewer's own message")
	}
	if view.LastMessage.Snippet != "latest" {
		t.Errorf("snippet = %q, want the inbox snippet", view.LastMessage.Snippet)
	}
}

func TestNewThreadViewWithoutStubsHasNoLastMessage(t *testing.T) {
	view := newThreadView(&slidetypes.ThreadInfo{ID: "dm-id"}, 111)

	if view.LastMessage != nil {
		t.Errorf("last_message = %+v, want nil without slide_messages", view.LastMessage)
	}
}

func TestNormalizeWaveform(t *testing.T) {
	if got := normalizeWaveform(nil); got != nil {
		t.Errorf("normalizeWaveform(nil) = %v, want nil", got)
	}

	normalized := normalizeWaveform([]any{0.0, 0.5, 1.0})
	if len(normalized) != 3 || normalized[1] != 0.5 || normalized[2] != 1 {
		t.Errorf("normalized = %v", normalized)
	}

	scaled := normalizeWaveform([]any{0.0, 127.5, 255.0})
	if len(scaled) != 3 || scaled[1] != 0.5 || scaled[2] != 1 {
		t.Errorf("scaled = %v", scaled)
	}

	wrapped := normalizeWaveform([]any{map[string]any{"amplitude": 0.25}, "skip", -1.0})
	if len(wrapped) != 2 || wrapped[0] != 0.25 || wrapped[1] != 0 {
		t.Errorf("wrapped = %v", wrapped)
	}
}

func TestNewMessageViewNormalizesSharedReel(t *testing.T) {
	timestamp := jsontime.UnixMilliString{Time: time.UnixMilli(1_700_000_000_000)}
	message := &slidetypes.Message{
		MessageID:   "mid.reel",
		SenderFBID:  222,
		TimestampMS: timestamp,
		Content: slidetypes.MessageContentWrapper{
			TypeName: "SlideMessageXMAContent",
			Content: &slidetypes.MessageContentXMA{
				XMATextBody: "watch this",
				XMA: &slidetypes.XMAContent{
					Typename:  "XDTReelShare",
					TargetID:  "123456789",
					TargetURL: "https://www.instagram.com/reel/ABC_123/?igsh=xyz",
					PreviewImage: &slidetypes.XMAPreviewImage{
						URL:         "https://cdn.example.invalid/reel.jpg",
						FallbackURL: "https://cdn.example.invalid/reel-fallback.jpg",
						Width:       1080,
						Height:      1920,
					},
				},
			},
		},
	}

	view := newMessageView(message, 111, nil)
	if view.Kind != "reel" || view.MediaCount != 1 {
		t.Errorf("kind/media_count = %q/%d, want reel/1", view.Kind, view.MediaCount)
	}
	if view.Text != "watch this" {
		t.Errorf("text = %q, want the XMA body", view.Text)
	}
	if len(view.Media) != 1 {
		t.Fatalf("media = %+v, want one reel", view.Media)
	}
	media := view.Media[0]
	if media.Type != "reel" || media.TargetID != "123456789" || media.Shortcode != "ABC_123" {
		t.Errorf("reel media = %+v, want type reel with target ID and shortcode", media)
	}
	if media.PreviewURL != "https://cdn.example.invalid/reel.jpg" ||
		media.PreviewFallbackURL != "https://cdn.example.invalid/reel-fallback.jpg" ||
		media.Width != 1080 || media.Height != 1920 {
		t.Errorf("reel preview = %+v", media)
	}
}

func TestNewMessageViewNormalizesReelCommentShare(t *testing.T) {
	shortcode, expectedID := randomTestShortcodeAndID(t)
	author := randomTestToken("author")
	comment := randomTestToken("comment")
	previewURL := "https://cdn.example.invalid/" + randomTestToken("reel") + ".jpg"
	width := 1 + rand.IntN(2000)
	height := 1 + rand.IntN(2000)
	message := &slidetypes.Message{
		MessageID:  randomTestToken("mid.reel-comment"),
		SenderFBID: 222,
		Content: slidetypes.MessageContentWrapper{
			TypeName: "SlideMessageXMAContent",
			Content: &slidetypes.MessageContentXMA{
				XMA: &slidetypes.XMAContent{
					Typename:     "SlideMessageLayeredXMA",
					TargetURL:    "https://www.instagram.com/reel/" + shortcode + "/",
					XMATitle:     author,
					SubtitleText: comment,
					PreviewImage: &slidetypes.XMAPreviewImage{
						URL:    previewURL,
						Width:  width,
						Height: height,
					},
				},
			},
		},
	}

	view := newMessageView(message, 111, nil)
	if view.Kind != "reel" || view.MediaCount != 1 {
		t.Fatalf("kind/media_count = %q/%d, want reel/1", view.Kind, view.MediaCount)
	}
	if len(view.Media) != 1 {
		t.Fatalf("media = %+v, want one reel", view.Media)
	}
	media := view.Media[0]
	if media.Type != "reel" || media.TargetID != expectedID || media.Shortcode != shortcode {
		t.Errorf("reel media = %+v, want decoded target ID %s and shortcode %s", media, expectedID, shortcode)
	}
	if media.TargetURL != "https://www.instagram.com/reel/"+shortcode+"/" {
		t.Errorf("target_url = %q, want reel URL for %s", media.TargetURL, shortcode)
	}
	if media.PreviewURL != previewURL || media.Width != width || media.Height != height {
		t.Errorf("preview = %+v, want %s %dx%d", media, previewURL, width, height)
	}
	if media.Title != author || media.Subtitle != comment {
		t.Errorf("comment = %q/%q, want %q/%q", media.Title, media.Subtitle, author, comment)
	}
}

func TestNewMessageViewNormalizesSharedPost(t *testing.T) {
	timestamp := jsontime.UnixMilliString{Time: time.UnixMilli(1_700_000_000_000)}
	message := &slidetypes.Message{
		MessageID:   "mid.post",
		SenderFBID:  222,
		TimestampMS: timestamp,
		Content: slidetypes.MessageContentWrapper{
			TypeName: "SlideMessageXMAContent",
			Content: &slidetypes.MessageContentXMA{
				XMA: &slidetypes.XMAContent{
					Typename:  "XDTMediaShare",
					TargetID:  "987654321",
					TargetURL: "https://www.instagram.com/p/POST123/?igsh=xyz&carousel_share_child_media_id=555",
					PreviewImage: &slidetypes.XMAPreviewImage{
						URL:    "https://cdn.example.invalid/post.jpg",
						Width:  1080,
						Height: 1350,
					},
				},
			},
		},
	}

	view := newMessageView(message, 111, nil)
	if view.Kind != "post" || view.MediaCount != 1 {
		t.Errorf("kind/media_count = %q/%d, want post/1", view.Kind, view.MediaCount)
	}
	if len(view.Media) != 1 {
		t.Fatalf("media = %+v, want one post", view.Media)
	}
	media := view.Media[0]
	if media.Type != "post" || media.TargetID != "987654321" || media.Shortcode != "POST123" {
		t.Errorf("post media = %+v, want type post with target ID and shortcode", media)
	}
	if media.TargetURL != "https://www.instagram.com/p/POST123/?igsh=xyz&carousel_share_child_media_id=555" {
		t.Errorf("target_url = %q", media.TargetURL)
	}
	if media.PreviewURL != "https://cdn.example.invalid/post.jpg" || media.Width != 1080 || media.Height != 1350 {
		t.Errorf("preview = %+v, want the XMA preview", media)
	}
}

func TestXMAPostWithoutTargetIDDerivesMediaIDFromShortcode(t *testing.T) {
	shortcode, expectedID := randomTestShortcodeAndID(t)
	message := &slidetypes.Message{
		MessageID:  randomTestToken("mid.post-no-id"),
		SenderFBID: 222,
		Content: slidetypes.MessageContentWrapper{
			TypeName: "SlideMessageXMAContent",
			Content: &slidetypes.MessageContentXMA{
				XMA: &slidetypes.XMAContent{
					Typename:  "XDTMediaShare",
					TargetURL: "https://www.instagram.com/p/" + shortcode + "/",
				},
			},
		},
	}

	view := newMessageView(message, 111, nil)
	if view.Kind != "post" || view.MediaCount != 1 {
		t.Errorf("kind/media_count = %q/%d, want post/1", view.Kind, view.MediaCount)
	}
	if len(view.Media) != 1 {
		t.Fatalf("media = %+v, want one post", view.Media)
	}
	media := view.Media[0]
	if media.Type != "post" || media.TargetID != expectedID || media.Shortcode != shortcode {
		t.Errorf("media = %+v, want post with derived target ID %s and shortcode %s", media, expectedID, shortcode)
	}
}

func TestNewMessageViewNormalizesEndedLiveLocation(t *testing.T) {
	tests := []struct {
		name string
		xma  *slidetypes.XMAContent
		want func(t *testing.T, view MessageView)
	}{
		{
			name: "ended",
			xma: &slidetypes.XMAContent{
				Typename:     "SlideMessageStandardXMA",
				TitleText:    "Location expired",
				SubtitleText: "Maya Chen stopped sharing",
			},
			want: func(t *testing.T, view MessageView) {
				if view.Kind != "location-ended" {
					t.Errorf("kind = %q, want location-ended", view.Kind)
				}
				if view.Text != "Location expired" {
					t.Errorf("text = %q, want Location expired", view.Text)
				}
				if view.MediaCount != 0 {
					t.Errorf("media_count = %d, want 0", view.MediaCount)
				}
				if len(view.Media) != 0 {
					t.Errorf("media = %+v, want none", view.Media)
				}
			},
		},
		{
			name: "ordinary link is not ended",
			xma: &slidetypes.XMAContent{
				Typename:  "SlideMessageStandardXMA",
				TitleText: "example.com",
				TargetURL: "https://example.com/story-time",
				PreviewImage: &slidetypes.XMAPreviewImage{
					URL:    "https://cdn.example.invalid/p.png",
					Width:  1200,
					Height: 800,
				},
			},
			want: func(t *testing.T, view MessageView) {
				if view.Kind != "link" {
					t.Errorf("kind = %q, want link", view.Kind)
				}
				if view.MediaCount != 1 {
					t.Errorf("media_count = %d, want 1", view.MediaCount)
				}
				if len(view.Media) != 1 {
					t.Fatalf("media = %+v, want one link", view.Media)
				}
				if view.Media[0].URL != "https://example.com/story-time" {
					t.Errorf("media url = %q, want the target URL", view.Media[0].URL)
				}
			},
		},
	}

	for _, test := range tests {
		t.Run(test.name, func(t *testing.T) {
			message := &slidetypes.Message{
				MessageID:  "mid.location",
				SenderFBID: 222,
				Content: slidetypes.MessageContentWrapper{
					TypeName: "SlideMessageXMAContent",
					Content: &slidetypes.MessageContentXMA{
						XMA: test.xma,
					},
				},
			}

			test.want(t, newMessageView(message, 111, nil))
		})
	}
}

func TestNewMessageViewKeepsLiveLocationAsLink(t *testing.T) {
	const (
		deepLink   = "instagram://live_location/?latitude=12.345&longitude=-56.789&session_id=abc"
		previewURL = "https://cdn.example.invalid/map.png"
	)
	message := &slidetypes.Message{
		MessageID:  "mid.live",
		SenderFBID: 222,
		Content: slidetypes.MessageContentWrapper{
			TypeName: "SlideMessageXMAContent",
			Content: &slidetypes.MessageContentXMA{
				XMA: &slidetypes.XMAContent{
					Typename:     "SlideMessageStandardXMA",
					TitleText:    "Live location",
					SubtitleText: "Maya Chen is sharing",
					TargetURL:    deepLink,
					PreviewImage: &slidetypes.XMAPreviewImage{
						URL:    previewURL,
						Width:  545,
						Height: 280,
					},
				},
			},
		},
	}

	view := newMessageView(message, 111, nil)
	if view.Kind != "link" || view.MediaCount != 1 {
		t.Fatalf("kind/media_count = %q/%d, want link/1", view.Kind, view.MediaCount)
	}
	if len(view.Media) != 1 {
		t.Fatalf("media = %+v, want one link", view.Media)
	}
	media := view.Media[0]
	if media.Type != "link" {
		t.Errorf("media type = %q, want link", media.Type)
	}
	if media.URL != deepLink {
		t.Errorf("media url = %q, want the deep link", media.URL)
	}
	if media.PreviewURL != previewURL {
		t.Errorf("preview = %q, want map preview", media.PreviewURL)
	}
	if media.Width != 545 || media.Height != 280 {
		t.Errorf("preview size = %dx%d, want 545x280", media.Width, media.Height)
	}
}

func TestNewMessageViewNormalizesMusicShare(t *testing.T) {
	const (
		previewURL  = "https://cdn.example.invalid/preview.mp4"
		artworkURL  = "https://cdn.example.invalid/artwork.jpg"
		attribution = "https://www.instagram.com/_u/demoartist"
	)

	// AudioTrack is an anonymous struct upstream, so its fields are assigned
	// after construction.
	musicSticker := func() *slidetypes.MessageContentMusicSticker {
		sticker := &slidetypes.MessageContentMusicSticker{
			AttributionLink: attribution,
			PreviewURL:      artworkURL,
		}
		sticker.AudioTrack.Web30SPreviewDownloadURL = previewURL
		sticker.AudioTrack.Title = "Night Drive"
		sticker.AudioTrack.DisplayArtist = "Demo Artist"
		return sticker
	}

	t.Run("preview and artwork", func(t *testing.T) {
		message := &slidetypes.Message{
			MessageID:  "mid.music",
			SenderFBID: 222,
			Content: slidetypes.MessageContentWrapper{
				TypeName: "SlideMessageMusicStickerXMAContent",
				Content:  musicSticker(),
			},
		}

		view := newMessageView(message, 111, nil)
		if view.Kind != "music" {
			t.Errorf("kind = %q, want music", view.Kind)
		}
		if view.Text != "" {
			t.Errorf("text = %q, want empty (the track name lives on the media item)", view.Text)
		}
		if view.MediaCount != 1 {
			t.Errorf("media_count = %d, want 1", view.MediaCount)
		}
		if len(view.Media) != 1 {
			t.Errorf("media = %+v, want one music item", view.Media)
		} else {
			media := view.Media[0]
			if media.Type != "music" {
				t.Errorf("media type = %q, want music", media.Type)
			}
			if media.URL != previewURL {
				t.Errorf("media url = %q, want the 30s preview %q", media.URL, previewURL)
			}
			if media.PreviewURL != artworkURL {
				t.Errorf("media preview_url = %q, want the artwork %q", media.PreviewURL, artworkURL)
			}
			if media.TargetURL != attribution {
				t.Errorf("media target_url = %q, want the artist attribution %q", media.TargetURL, attribution)
			}
		}

		// MediaView.Title and Subtitle are the new contract; assert on the JSON
		// the app receives, which compiles before those fields exist.
		payload, err := json.Marshal(view)
		if err != nil {
			t.Fatalf("marshal view: %v", err)
		}
		if !strings.Contains(string(payload), `"title":"Night Drive"`) {
			t.Errorf("view JSON = %s, want a music item with \"title\":\"Night Drive\"", payload)
		}
		if !strings.Contains(string(payload), `"subtitle":"Demo Artist"`) {
			t.Errorf("view JSON = %s, want a music item with \"subtitle\":\"Demo Artist\"", payload)
		}
	})

	t.Run("no preview and no artwork names the track", func(t *testing.T) {
		sticker := &slidetypes.MessageContentMusicSticker{AttributionLink: attribution}
		sticker.AudioTrack.Title = "Night Drive"
		sticker.AudioTrack.DisplayArtist = "Demo Artist"

		view := newMessageView(&slidetypes.Message{
			MessageID:  "mid.music-bare",
			SenderFBID: 222,
			Content: slidetypes.MessageContentWrapper{
				TypeName: "SlideMessageMusicStickerXMAContent",
				Content:  sticker,
			},
		}, 111, nil)
		if view.Kind != "music" {
			t.Errorf("kind = %q, want music", view.Kind)
		}
		if view.MediaCount != 0 {
			t.Errorf("media_count = %d, want 0 without a preview URL or artwork", view.MediaCount)
		}
		if len(view.Media) != 0 {
			t.Errorf("media = %+v, want none without a preview URL or artwork", view.Media)
		}
		if view.Text != "Night Drive" {
			t.Errorf("text = %q, want the track name instead of an empty bubble", view.Text)
		}
	})
}

func TestNewMessageViewNormalizesStoryShare(t *testing.T) {
	message := &slidetypes.Message{
		MessageID:  "mid.story",
		SenderFBID: 222,
		Content: slidetypes.MessageContentWrapper{
			TypeName: "SlideMessageXMAContent",
			Content: &slidetypes.MessageContentXMA{
				XMA: &slidetypes.XMAContent{
					Typename:  "XDTStoryShare",
					TargetURL: "https://www.instagram.com/stories/someone/1234567890/?reel_id=987654321",
					PreviewImage: &slidetypes.XMAPreviewImage{
						URL:    "https://cdn.example.invalid/story.jpg",
						Width:  1080,
						Height: 1920,
					},
				},
			},
		},
	}

	view := newMessageView(message, 111, nil)
	if view.Kind != "story" || view.MediaCount != 1 {
		t.Errorf("kind/media_count = %q/%d, want story/1", view.Kind, view.MediaCount)
	}
	if len(view.Media) != 1 {
		t.Fatalf("media = %+v, want one story", view.Media)
	}
	media := view.Media[0]
	if media.Type != "story" || media.TargetID != "1234567890" {
		t.Errorf("story media = %+v, want type story with target ID from path", media)
	}
	if media.TargetURL != "https://www.instagram.com/stories/someone/1234567890/?reel_id=987654321" {
		t.Errorf("target_url = %q", media.TargetURL)
	}
	if media.PreviewURL != "https://cdn.example.invalid/story.jpg" {
		t.Errorf("preview = %q", media.PreviewURL)
	}
}

func TestXMAStoryWithoutNumericIDFallsBackToLink(t *testing.T) {
	message := &slidetypes.Message{
		MessageID:  "mid.story-no-id",
		SenderFBID: 222,
		Content: slidetypes.MessageContentWrapper{
			TypeName: "SlideMessageXMAContent",
			Content: &slidetypes.MessageContentXMA{
				XMA: &slidetypes.XMAContent{
					Typename:  "XDTStoryShare",
					TargetURL: "https://www.instagram.com/stories/someone/",
				},
			},
		},
	}

	view := newMessageView(message, 111, nil)
	if view.Kind != "story" || view.MediaCount != 1 {
		t.Errorf("kind/media_count = %q/%d, want story/1", view.Kind, view.MediaCount)
	}
	if len(view.Media) != 1 || view.Media[0].Type != "link" {
		t.Fatalf("media = %+v, want a link fallback", view.Media)
	}
}

func TestXMAReelWithoutTargetIDDerivesMediaIDFromShortcode(t *testing.T) {
	shortcode, expectedID := randomTestShortcodeAndID(t)
	message := &slidetypes.Message{
		MessageID:  randomTestToken("mid.reel-no-id"),
		SenderFBID: 222,
		Content: slidetypes.MessageContentWrapper{
			TypeName: "SlideMessageXMAContent",
			Content: &slidetypes.MessageContentXMA{
				XMA: &slidetypes.XMAContent{
					Typename:  "XDTReelShare",
					TargetURL: "https://www.instagram.com/reel/" + shortcode + "/",
				},
			},
		},
	}

	view := newMessageView(message, 111, nil)
	if view.Kind != "reel" || view.MediaCount != 1 {
		t.Errorf("kind/media_count = %q/%d, want reel/1", view.Kind, view.MediaCount)
	}
	if len(view.Media) != 1 {
		t.Fatalf("media = %+v, want one reel", view.Media)
	}
	media := view.Media[0]
	if media.Type != "reel" || media.TargetID != expectedID || media.Shortcode != shortcode {
		t.Errorf("media = %+v, want reel with derived target ID %s and shortcode %s", media, expectedID, shortcode)
	}
}

func TestExpiredStoryPlaceholderShowsText(t *testing.T) {
	message := &slidetypes.Message{
		MessageID:  "mid.story-expired",
		SenderFBID: 222,
		Content: slidetypes.MessageContentWrapper{
			TypeName: "SlideMessageXMAContent",
			Content: &slidetypes.MessageContentXMA{
				XMA: &slidetypes.XMAContent{
					Typename:        "SlideMessageExpiredPlaceholderXMA",
					EyebrowText:     "Shared matt bernstein's story",
					CaptionBodyText: "Story unavailable",
				},
			},
		},
	}

	view := newMessageView(message, 111, nil)
	if view.Kind != "story-unavailable" || view.MediaCount != 0 {
		t.Errorf("kind/media_count = %q/%d, want story-unavailable/0", view.Kind, view.MediaCount)
	}
	if len(view.Media) != 0 {
		t.Errorf("media = %+v, want no media for an expired story", view.Media)
	}
	want := "Shared matt bernstein's story. Story unavailable."
	if view.Text != want {
		t.Errorf("text = %q, want %q", view.Text, want)
	}
}

func TestXMAWithoutTargetURLUsesSnippet(t *testing.T) {
	message := &slidetypes.Message{
		MessageID:  "mid.empty",
		SenderFBID: 222,
		IGDSnippet: "Sent a post",
		Content: slidetypes.MessageContentWrapper{
			TypeName: "SlideMessageXMAContent",
			Content: &slidetypes.MessageContentXMA{
				XMA: &slidetypes.XMAContent{Typename: "XDTMediaShare"},
			},
		},
	}

	view := newMessageView(message, 111, nil)
	if view.Kind != "link" || view.MediaCount != 0 {
		t.Errorf("kind/media_count = %q/%d, want link/0", view.Kind, view.MediaCount)
	}
	if view.Text != "Sent a post" {
		t.Errorf("text = %q, want the inbox snippet fallback", view.Text)
	}
}

func TestSharedReelTarget(t *testing.T) {
	missingIDShortcode, missingIDExpected := randomTestShortcodeAndID(t)
	nonNumericShortcode, nonNumericExpected := randomTestShortcodeAndID(t)
	nonNumericTargetID := randomTestToken("bad")
	cases := []struct {
		name          string
		xma           *slidetypes.XMAContent
		wantOK        bool
		wantTargetID  string
		wantShortcode string
	}{
		{
			name:          "reel URL",
			xma:           &slidetypes.XMAContent{TargetID: "1", TargetURL: "https://www.instagram.com/reel/ABC_123/?igsh=xyz"},
			wantOK:        true,
			wantTargetID:  "1",
			wantShortcode: "ABC_123",
		},
		{
			name:          "reels URL",
			xma:           &slidetypes.XMAContent{TargetID: "2", TargetURL: "https://www.instagram.com/reels/XYZ-9/"},
			wantOK:        true,
			wantTargetID:  "2",
			wantShortcode: "XYZ-9",
		},
		{
			name:          "redirect URL",
			xma:           &slidetypes.XMAContent{TargetID: "3", TargetURL: "https://l.instagram.com/?u=https%3A%2F%2Fwww.instagram.com%2Freel%2FREDIRECT%2F"},
			wantOK:        true,
			wantTargetID:  "3",
			wantShortcode: "REDIRECT",
		},
		{
			name:          "typename fallback without URL",
			xma:           &slidetypes.XMAContent{TargetID: "4", Typename: "XDTReelShare"},
			wantOK:        true,
			wantTargetID:  "4",
			wantShortcode: "",
		},
		{
			name:   "post URL",
			xma:    &slidetypes.XMAContent{TargetID: "5", TargetURL: "https://www.instagram.com/p/POST123/"},
			wantOK: false,
		},
		{
			name:   "story URL",
			xma:    &slidetypes.XMAContent{TargetURL: "https://www.instagram.com/stories/someone/123/"},
			wantOK: false,
		},
		{
			name:          "missing target ID",
			xma:           &slidetypes.XMAContent{TargetURL: "https://www.instagram.com/reel/" + missingIDShortcode + "/"},
			wantOK:        true,
			wantTargetID:  missingIDExpected,
			wantShortcode: missingIDShortcode,
		},
		{
			name:          "non-numeric target ID",
			xma:           &slidetypes.XMAContent{TargetID: nonNumericTargetID, TargetURL: "https://www.instagram.com/reel/" + nonNumericShortcode + "/"},
			wantOK:        true,
			wantTargetID:  nonNumericExpected,
			wantShortcode: nonNumericShortcode,
		},
		{
			name:   "nil XMA",
			xma:    nil,
			wantOK: false,
		},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			targetID, shortcode, ok := sharedReelTarget(tc.xma)
			if ok != tc.wantOK {
				t.Fatalf("ok = %v, want %v", ok, tc.wantOK)
			}
			if targetID != tc.wantTargetID || shortcode != tc.wantShortcode {
				t.Errorf("target/shortcode = %q/%q, want %q/%q", targetID, shortcode, tc.wantTargetID, tc.wantShortcode)
			}
		})
	}
}

func TestUnknownMessageUsesSnippet(t *testing.T) {
	message := &slidetypes.Message{
		MessageID:  "mid.unknown",
		SenderFBID: 222,
		IGDSnippet: "Sent a post",
		Content: slidetypes.MessageContentWrapper{
			TypeName: "SlideMessageUnknownContent",
			Content:  slidetypes.MessageContentUnknown{},
		},
	}

	view := newMessageView(message, 111, nil)
	if view.Kind != "unknown" {
		t.Errorf("kind = %q, want unknown", view.Kind)
	}
	if view.Text != "Sent a post" {
		t.Errorf("text = %q, want the inbox snippet fallback", view.Text)
	}
}

func TestAIRichResponseStubFallsBackToSnippet(t *testing.T) {
	stub := &slidetypes.Message{
		MessageID:   "mid.ai-stub",
		SenderFBID:  222,
		ContentType: "GEN_AI_RICH_RESPONSE_XMA",
		IGDSnippet:  "Here is the answer.",
		TimestampMS: jsontime.UnixMilliString{Time: time.UnixMilli(1_700_000_000_001)},
		Content: slidetypes.MessageContentWrapper{
			TypeName: "SlideMessageGenAIRichResponseXMAContent",
			Content:  &slidetypes.MessageContentAIRichResponse{},
		},
	}
	thread := &slidetypes.ThreadInfo{
		ID:            "thread-ai",
		ThreadSubtype: slidetypes.ThreadSubtypeAIBot,
		SlideMessages: &slidetypes.SlideMessages{
			Edges: []slidetypes.Node[*slidetypes.Message]{{Node: stub}},
		},
	}

	threadView := newThreadView(thread, 111)
	if threadView.LastMessage == nil {
		t.Fatal("last_message = nil, want AI preview")
	}
	if threadView.LastMessage.Kind != "ai" || threadView.LastMessage.Text != "Here is the answer." {
		t.Errorf("last_message = %+v, want kind=ai text=%q", threadView.LastMessage, "Here is the answer.")
	}

	stubView := newMessageView(stub, 111, nil)
	if !stubView.NeedsSync {
		t.Error("empty AI stub should set needs_sync")
	}

	full := &slidetypes.Message{
		MessageID:   "mid.ai-full",
		SenderFBID:  222,
		ContentType: "GEN_AI_RICH_RESPONSE_XMA",
		Content: slidetypes.MessageContentWrapper{
			TypeName: "SlideMessageGenAIRichResponseXMAContent",
			Content:  &slidetypes.MessageContentAIRichResponse{UnifiedResponse: "Full answer."},
		},
	}
	fullView := newMessageView(full, 111, nil)
	if fullView.Kind != "ai" || fullView.Text != "Full answer." || fullView.NeedsSync {
		t.Errorf("full AI view = %+v, want kind=ai text=%q needs_sync=false", fullView, "Full answer.")
	}
}

func TestDegradedAIPlaceholderXMAUsesSnippetAndRequestsSync(t *testing.T) {
	message := &slidetypes.Message{
		MessageID:     "mid.ai-dgw",
		SenderFBID:    222,
		ContentType:   "GEN_AI_RICH_RESPONSE_XMA",
		BotResponseID: "resp-1",
		IGDSnippet:    "ok",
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
	}

	view := newMessageView(message, 111, nil)
	if view.Kind != "ai" || view.ContentType != "GEN_AI_RICH_RESPONSE_XMA" {
		t.Errorf("kind/content_type = %q/%q, want ai/GEN_AI_RICH_RESPONSE_XMA", view.Kind, view.ContentType)
	}
	if view.Text != "ok" {
		t.Errorf("text = %q, want %q", view.Text, "ok")
	}
	if view.MediaCount != 0 || len(view.Media) != 0 {
		t.Errorf("media_count/media = %d/%+v, want empty", view.MediaCount, view.Media)
	}
	if !view.NeedsSync {
		t.Error("degraded AI placeholder should set needs_sync")
	}
}

func TestMessageViewNormalizesMentions(t *testing.T) {
	message := &slidetypes.Message{
		MessageID: "mid.mentions",
		Content: slidetypes.MessageContentWrapper{
			TypeName: "SlideMessageTextContent",
			Content: &slidetypes.MessageContentText{
				TextBody: "hey @maya and @everyone",
			},
		},
		Mentions: slidetypes.MentionList{
			nil,
			{
				Offset:           14,
				Length:           9,
				ProfileRangeType: slidetypes.ProfileRangeTypeThread,
				UserFBID:         200000000000000,
			},
			{
				Offset:           4,
				Length:           5,
				ProfileRangeType: slidetypes.ProfileRangeTypeProfile,
				UserFBID:         42,
			},
			{
				Offset:           -1,
				Length:           3,
				ProfileRangeType: slidetypes.ProfileRangeTypeProfile,
				UserFBID:         99,
			},
			{
				Offset:           0,
				Length:           0,
				ProfileRangeType: slidetypes.ProfileRangeTypeProfile,
				UserFBID:         99,
			},
		},
	}

	view := newMessageView(message, 111, nil)
	if len(view.Mentions) != 2 {
		t.Fatalf("mentions len = %d, want 2 (%+v)", len(view.Mentions), view.Mentions)
	}
	if got := view.Mentions[0]; got != (MentionView{Offset: 4, Length: 5, Type: MentionTypePerson, FBID: 42}) {
		t.Errorf("mentions[0] = %+v, want person at 4..9 fbid=42", got)
	}
	if got := view.Mentions[1]; got != (MentionView{Offset: 14, Length: 9, Type: MentionTypeEveryone, FBID: 200000000000000}) {
		t.Errorf("mentions[1] = %+v, want everyone at 14..23 fbid=200000000000000", got)
	}
}

func TestMessageViewNormalizesEditHistory(t *testing.T) {
	message := &slidetypes.Message{
		MessageID:   "mid.edited",
		TimestampMS: jsontime.UnixMilliString{Time: time.UnixMilli(1_700_000_000_000)},
		Content: slidetypes.MessageContentWrapper{
			TypeName: "SlideMessageTextContent",
			Content: &slidetypes.MessageContentText{
				TextBody: "final text",
			},
		},
		SlideEditHistory: []slidetypes.MessageEditHistoryEntry{
			{
				Body:        "second draft",
				TimestampMS: jsontime.UnixMilliString{Time: time.UnixMilli(1_700_000_060_000)},
			},
			{
				Body:        "   ",
				TimestampMS: jsontime.UnixMilliString{Time: time.UnixMilli(1_700_000_070_000)},
			},
			{
				Body:        "first draft",
				TimestampMS: jsontime.UnixMilliString{Time: time.UnixMilli(1_700_000_000_000)},
			},
			{
				Body:        "second draft",
				TimestampMS: jsontime.UnixMilliString{Time: time.UnixMilli(1_700_000_060_000)},
			},
		},
	}

	view := newMessageView(message, 111, nil)
	if len(view.EditHistory) != 2 {
		t.Fatalf("edit_history len = %d, want 2 (%+v)", len(view.EditHistory), view.EditHistory)
	}
	if got := view.EditHistory[0]; got != (EditHistoryEntryView{Text: "first draft", TimestampMS: 1_700_000_000_000}) {
		t.Errorf("edit_history[0] = %+v, want first draft at 1700000000000", got)
	}
	if got := view.EditHistory[1]; got != (EditHistoryEntryView{Text: "second draft", TimestampMS: 1_700_000_060_000}) {
		t.Errorf("edit_history[1] = %+v, want second draft at 1700000060000", got)
	}
	if view.EditedAtMS != 1_700_000_060_000 {
		t.Errorf("edited_at_ms = %d, want 1700000060000", view.EditedAtMS)
	}
}

func randomTestToken(prefix string) string {
	return prefix + "-" + strconv.FormatUint(rand.Uint64(), 36)
}

// randomTestShortcodeAndID generates a random numeric ID and encodes it with
// Instagram's base64 alphabet, so tests do not depend on any fixed shortcode.
func randomTestShortcodeAndID(t *testing.T) (shortcode, id string) {
	t.Helper()
	idValue := uint64(rand.Int64N(1<<62)) + 1
	const alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
	var reversed []byte
	for value := idValue; value > 0; value /= 64 {
		reversed = append(reversed, alphabet[value%64])
	}
	for left, right := 0, len(reversed)-1; left < right; left, right = left+1, right-1 {
		reversed[left], reversed[right] = reversed[right], reversed[left]
	}
	return string(reversed), strconv.FormatUint(idValue, 10)
}

func TestMessageViewEmptyEditHistoryOmitted(t *testing.T) {
	message := &slidetypes.Message{
		MessageID: "mid.plain",
		Content: slidetypes.MessageContentWrapper{
			TypeName: "SlideMessageTextContent",
			Content:  &slidetypes.MessageContentText{TextBody: "hello"},
		},
	}

	view := newMessageView(message, 111, nil)
	if len(view.EditHistory) != 0 || view.EditedAtMS != 0 {
		t.Errorf("unedited message got history=%+v edited_at_ms=%d", view.EditHistory, view.EditedAtMS)
	}
}
