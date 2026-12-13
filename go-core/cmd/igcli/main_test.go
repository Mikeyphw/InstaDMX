package main

import (
	"bytes"
	"io"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/goldrift/instadm/go-core/igcore"
)

func TestPrintMailbox(t *testing.T) {
	view := &igcore.MailboxView{
		ProtocolVersion: "test",
		Viewer: igcore.ViewerView{
			IGID:     "ig-viewer",
			Username: "me",
			Name:     "Me",
			FBID:     111,
		},
		SeqID:       42,
		HasNextPage: true,
		Threads: []igcore.ThreadView{
			{
				ID:             "short-id",
				ThreadFBID:     "thread-fbid",
				Title:          "Test Thread",
				LastActivityMS: 1_700_000_000_000,
				Folder:         "PRIMARY",
				MarkedAsUnread: true,
			},
		},
	}

	var output bytes.Buffer
	printMailbox(&output, view)
	rendered := output.String()

	for _, want := range []string{
		"Logged in as Me (@me)",
		"seq_id: 42",
		"threads: 1 (more available)",
		"short-id",
		"Test Thread",
		"PRIMARY",
		"unread",
	} {
		if !strings.Contains(rendered, want) {
			t.Errorf("output does not contain %q:\n%s", want, rendered)
		}
	}
}

func TestPrintThread(t *testing.T) {
	detail := &igcore.ThreadDetailView{
		ProtocolVersion: "test",
		Thread: igcore.ThreadView{
			ID:         "short-id",
			ThreadFBID: "thread-fbid",
			Title:      "Test Thread",
			Folder:     "PRIMARY",
			Subtype:    "IG_ONLY_ONE_TO_ONE",
			Participants: []igcore.ParticipantView{
				{IGID: "ig-other", FBID: 222, Username: "other", Name: "Other Person"},
			},
		},
		Messages: []igcore.MessageView{
			{
				ID:          "m1",
				SenderFBID:  222,
				SenderName:  "Other Person",
				TimestampMS: 1_700_000_000_000,
				Kind:        "text",
				Text:        "hello",
			},
			{
				ID:           "m2",
				SenderFBID:   111,
				IsFromViewer: true,
				TimestampMS:  1_700_000_001_000,
				Kind:         "image",
				MediaCount:   1,
			},
		},
		HasMoreOlder: true,
	}

	var output bytes.Buffer
	printThread(&output, detail)
	rendered := output.String()

	for _, want := range []string{
		"Thread: Test Thread",
		"ID: short-id",
		"Participants: Other Person",
		"Messages: 2 (older messages available)",
		"hello",
		"me",
		"image",
	} {
		if !strings.Contains(rendered, want) {
			t.Errorf("output does not contain %q:\n%s", want, rendered)
		}
	}
}

func TestPrintThreadUsesParticipantNickname(t *testing.T) {
	detail := &igcore.ThreadDetailView{
		ProtocolVersion: "test",
		Thread: igcore.ThreadView{
			ID:    "short-id",
			Title: "Maya",
			Participants: []igcore.ParticipantView{
				{IGID: "ig-maya", FBID: 222, Username: "maya.chen", Name: "Maya Chen", Nickname: "Maya"},
			},
		},
	}

	var output bytes.Buffer
	printThread(&output, detail)

	if got := output.String(); !strings.Contains(got, "Participants: Maya\n") {
		t.Errorf("output does not use nickname in Participants line:\n%s", got)
	}
}

func TestDisplayMessageText(t *testing.T) {
	tests := []struct {
		name    string
		message igcore.MessageView
		want    string
	}{
		{name: "text", message: igcore.MessageView{Text: "hi"}, want: "hi"},
		{name: "image", message: igcore.MessageView{Kind: "image", MediaCount: 2}, want: "[image x2]"},
		{name: "sticker", message: igcore.MessageView{Kind: "sticker"}, want: "[sticker]"},
		{name: "unknown", message: igcore.MessageView{Kind: "unknown", ContentType: "SlideMessageFutureContent"}, want: "[SlideMessageFutureContent]"},
		{name: "empty", message: igcore.MessageView{}, want: "(empty)"},
	}
	for _, test := range tests {
		t.Run(test.name, func(t *testing.T) {
			if got := displayMessageText(test.message); got != test.want {
				t.Errorf("displayMessageText = %q, want %q", got, test.want)
			}
		})
	}
}

func TestSingleLine(t *testing.T) {
	if got := singleLine("a\nb\rc\td"); got != "a b c d" {
		t.Errorf("singleLine = %q, want %q", got, "a b c d")
	}
}

func TestTruncate(t *testing.T) {
	if got := truncate("short", 10); got != "short" {
		t.Errorf("truncate short = %q", got)
	}
	if got := truncate("abcdefghij", 5); got != "abcd…" {
		t.Errorf("truncate long = %q, want %q", got, "abcd…")
	}
}

func TestPrintSendResult(t *testing.T) {
	result := &igcore.SendResult{
		ProtocolVersion:    "test",
		ThreadID:           "thread-1",
		OfflineThreadingID: "otid-1",
		MessageID:          "mid.$1",
		ID:                 "id-1",
		TimestampMS:        1_700_000_000_000,
		Text:               "hello",
	}

	var output bytes.Buffer
	printSendResult(&output, result)
	rendered := output.String()
	for _, want := range []string{"Sent message", "thread-1", "mid.$1", "otid-1", "hello"} {
		if !strings.Contains(rendered, want) {
			t.Errorf("output does not contain %q:\n%s", want, rendered)
		}
	}
}

func TestPrintThreadPage(t *testing.T) {
	page := &igcore.ThreadPageView{
		ProtocolVersion: "test",
		ThreadID:        "thread-1",
		Messages: []igcore.MessageView{
			{
				ID:          "message-1",
				SenderFBID:  222,
				SenderName:  "Other Person",
				TimestampMS: 1_700_000_000_000,
				Kind:        "text",
				Text:        "an older message",
			},
		},
		HasMoreOlder: true,
		OldestCursor: "cursor-2",
	}

	var output bytes.Buffer
	printThreadPage(&output, page)
	rendered := output.String()
	for _, want := range []string{"Thread: thread-1 (older page)", "Messages: 1", "an older message", "Next cursor: cursor-2"} {
		if !strings.Contains(rendered, want) {
			t.Errorf("output does not contain %q:\n%s", want, rendered)
		}
	}
}

func TestPrintNewDMResult(t *testing.T) {
	result := &igcore.NewDMResult{
		ProtocolVersion:    "test",
		RecipientFBID:      "123",
		ThreadID:           "thread-1",
		ThreadTitle:        "Recipient",
		OfflineThreadingID: "otid-1",
		MessageID:          "message-1",
		Text:               "hello",
		TimestampMS:        1_700_000_000_000,
	}
	var output bytes.Buffer
	printNewDMResult(&output, result)
	rendered := output.String()
	for _, want := range []string{"Sent new DM", "recipient: 123", "thread-1", "Recipient", "message-1", "otid-1", "hello"} {
		if !strings.Contains(rendered, want) {
			t.Errorf("output does not contain %q:\n%s", want, rendered)
		}
	}
}

func TestPrintSearchResults(t *testing.T) {
	result := &igcore.SearchView{
		ProtocolVersion: "test",
		Query:           "maya",
		Users: []igcore.SearchUserView{
			{FBID: 111, IGID: "42", Username: "maya.chen", Name: "Maya Chen", IsVerified: true},
			{FBID: 222, Username: "maya.design", Name: "Maya Design"},
		},
	}
	var output bytes.Buffer
	printSearchResults(&output, result)
	rendered := output.String()
	for _, want := range []string{"Found 2 account(s)", "@maya.chen", "Maya Chen (verified)", "fbid: 111", "@maya.design"} {
		if !strings.Contains(rendered, want) {
			t.Errorf("output does not contain %q:\n%s", want, rendered)
		}
	}
}

func TestRunSearchValidation(t *testing.T) {
	const fakeCookies = "sessionid=fake; csrftoken=fake; ds_user_id=1"

	t.Run("missing arguments", func(t *testing.T) {
		var stdout, stderr bytes.Buffer
		err := runSearch(nil, &stdout, &stderr)
		if err == nil || !strings.Contains(err.Error(), "usage: igcli search") {
			t.Errorf("error = %v", err)
		}
	})

	t.Run("empty query", func(t *testing.T) {
		var stdout, stderr bytes.Buffer
		err := runSearch([]string{"  ", "--cookie-header", fakeCookies}, &stdout, &stderr)
		if err == nil || !strings.Contains(err.Error(), "search query is empty") {
			t.Errorf("error = %v", err)
		}
	})
}

func TestRunSendNewValidation(t *testing.T) {
	const fakeCookies = "sessionid=fake; csrftoken=fake; ds_user_id=1"

	t.Run("missing arguments", func(t *testing.T) {
		var stdout, stderr bytes.Buffer
		err := runSendNew(nil, &stdout, &stderr)
		if err == nil || !strings.Contains(err.Error(), "usage: igcli send-new") {
			t.Errorf("error = %v", err)
		}
	})

	for _, test := range []struct {
		name string
		args []string
		want string
	}{
		{name: "empty recipient", args: []string{"", "hello", "--cookie-header", fakeCookies}, want: "recipient FBID is empty"},
		{name: "non-numeric recipient", args: []string{"abc", "hello", "--cookie-header", fakeCookies}, want: "must be numeric"},
		{name: "empty text", args: []string{"123", "", "--cookie-header", fakeCookies}, want: "text is required"},
	} {
		t.Run(test.name, func(t *testing.T) {
			var stdout, stderr bytes.Buffer
			err := runSendNew(test.args, &stdout, &stderr)
			if err == nil || !strings.Contains(err.Error(), test.want) {
				t.Errorf("error = %v, want %q", err, test.want)
			}
		})
	}
}

func TestPrintMuteResult(t *testing.T) {
	result := &igcore.MuteResult{
		ProtocolVersion:    "test",
		ThreadID:           "thread-1",
		MuteSeconds:        -1,
		IsMuted:            true,
		MuteUntilMS:        -1,
		OfflineThreadingID: "otid-1",
	}
	var output bytes.Buffer
	printMuteResult(&output, result)
	rendered := output.String()
	for _, want := range []string{"Thread mute updated", "thread-1", "muted: true", "seconds: -1", "permanent", "otid-1"} {
		if !strings.Contains(rendered, want) {
			t.Errorf("output does not contain %q:\n%s", want, rendered)
		}
	}
}

func TestPrintPinResult(t *testing.T) {
	result := &igcore.PinResult{
		ProtocolVersion: "test",
		ThreadID:        "thread-1",
		Pinned:          true,
	}
	var output bytes.Buffer
	printPinResult(&output, result)
	rendered := output.String()
	for _, want := range []string{"Thread pin updated", "thread-1", "pinned: true"} {
		if !strings.Contains(rendered, want) {
			t.Errorf("output does not contain %q:\n%s", want, rendered)
		}
	}
}

func TestRunMuteValidation(t *testing.T) {
	const fakeCookies = "sessionid=fake; csrftoken=fake; ds_user_id=1"

	t.Run("missing arguments", func(t *testing.T) {
		var stdout, stderr bytes.Buffer
		err := runMute(nil, &stdout, &stderr)
		if err == nil || !strings.Contains(err.Error(), "usage: igcli mute") {
			t.Errorf("error = %v", err)
		}
	})
	t.Run("empty thread", func(t *testing.T) {
		var stdout, stderr bytes.Buffer
		err := runMute([]string{"", "--cookie-header", fakeCookies}, &stdout, &stderr)
		if err == nil || !strings.Contains(err.Error(), "thread ID is empty") {
			t.Errorf("error = %v", err)
		}
	})
	t.Run("negative seconds", func(t *testing.T) {
		var stdout, stderr bytes.Buffer
		err := runMute([]string{"thread-id", "--seconds", "-2", "--cookie-header", fakeCookies}, &stdout, &stderr)
		if err == nil || !strings.Contains(err.Error(), "--seconds must be") {
			t.Errorf("error = %v", err)
		}
	})
}

func TestRunPinValidation(t *testing.T) {
	const fakeCookies = "sessionid=fake; csrftoken=fake; ds_user_id=1"

	t.Run("missing arguments", func(t *testing.T) {
		var stdout, stderr bytes.Buffer
		err := runPin(nil, &stdout, &stderr)
		if err == nil || !strings.Contains(err.Error(), "usage: igcli pin") {
			t.Errorf("error = %v", err)
		}
	})
	t.Run("empty thread", func(t *testing.T) {
		var stdout, stderr bytes.Buffer
		err := runPin([]string{"", "--cookie-header", fakeCookies}, &stdout, &stderr)
		if err == nil || !strings.Contains(err.Error(), "thread ID is empty") {
			t.Errorf("error = %v", err)
		}
	})
}

func TestPrintUnsendResult(t *testing.T) {
	result := &igcore.UnsendResult{
		ProtocolVersion: "test",
		ThreadID:        "thread-1",
		LongThreadID:    "long-thread-1",
		MessageID:       "message-1",
		Unsent:          true,
	}

	var output bytes.Buffer
	printUnsendResult(&output, result)
	rendered := output.String()
	for _, want := range []string{"Unsent message", "thread-1", "long-thread-1", "message-1", "unsent: true"} {
		if !strings.Contains(rendered, want) {
			t.Errorf("output does not contain %q:\n%s", want, rendered)
		}
	}
}

func TestRunUnsendValidation(t *testing.T) {
	const fakeCookies = "sessionid=fake; csrftoken=fake; ds_user_id=1"

	t.Run("missing arguments", func(t *testing.T) {
		var stdout, stderr bytes.Buffer
		err := runUnsend(nil, &stdout, &stderr)
		if err == nil || !strings.Contains(err.Error(), "usage: igcli unsend") {
			t.Errorf("error = %v, want usage error", err)
		}
	})

	for _, test := range []struct {
		name string
		args []string
		want string
	}{
		{name: "empty thread", args: []string{"", "message-1", "--cookie-header", fakeCookies}, want: "thread ID is empty"},
		{name: "empty message", args: []string{"thread-1", "", "--cookie-header", fakeCookies}, want: "message ID is empty"},
	} {
		t.Run(test.name, func(t *testing.T) {
			var stdout, stderr bytes.Buffer
			err := runUnsend(test.args, &stdout, &stderr)
			if err == nil || !strings.Contains(err.Error(), test.want) {
				t.Errorf("error = %v, want %q", err, test.want)
			}
		})
	}
}

func TestPrintEditResult(t *testing.T) {
	result := &igcore.EditResult{
		ProtocolVersion:    "test",
		ThreadID:           "thread-1",
		MessageID:          "message-1",
		OfflineThreadingID: "otid-1",
		Text:               "new text",
		TimestampMS:        1_700_000_000_000,
	}

	var output bytes.Buffer
	printEditResult(&output, result)
	rendered := output.String()
	for _, want := range []string{"Edited message", "thread-1", "message-1", "otid-1", "new text"} {
		if !strings.Contains(rendered, want) {
			t.Errorf("output does not contain %q:\n%s", want, rendered)
		}
	}
}

func TestRunEditValidation(t *testing.T) {
	const fakeCookies = "sessionid=fake; csrftoken=fake; ds_user_id=1"

	t.Run("missing arguments", func(t *testing.T) {
		var stdout, stderr bytes.Buffer
		err := runEdit(nil, &stdout, &stderr)
		if err == nil || !strings.Contains(err.Error(), "usage: igcli edit") {
			t.Errorf("error = %v, want usage error", err)
		}
	})

	for _, test := range []struct {
		name string
		args []string
		want string
	}{
		{name: "empty thread", args: []string{"", "message-1", "text", "--cookie-header", fakeCookies}, want: "thread ID is empty"},
		{name: "empty message", args: []string{"thread-1", "", "text", "--cookie-header", fakeCookies}, want: "message ID is empty"},
		{name: "empty text", args: []string{"thread-1", "message-1", "", "--cookie-header", fakeCookies}, want: "text is required"},
		{name: "invalid otid", args: []string{"thread-1", "message-1", "text", "--otid", "abc", "--cookie-header", fakeCookies}, want: "--otid must be"},
	} {
		t.Run(test.name, func(t *testing.T) {
			var stdout, stderr bytes.Buffer
			err := runEdit(test.args, &stdout, &stderr)
			if err == nil || !strings.Contains(err.Error(), test.want) {
				t.Errorf("error = %v, want %q", err, test.want)
			}
		})
	}
}

func TestPrintMediaList(t *testing.T) {
	message := &igcore.MessageView{
		ID:         "message-1",
		Kind:       "image",
		MediaCount: 3,
		Media: []igcore.MediaView{
			{
				Type:           "image",
				AttachmentFBID: "fbid-1",
				URL:            "https://cdn.example/full.jpg",
				PreviewURL:     "https://cdn.example/preview.jpg",
				Width:          640,
				Height:         480,
			},
			{Type: "video", DurationMS: 12_000},
			{Type: "image", ViewOnce: true, ViewMode: "viewed"},
		},
	}

	var output bytes.Buffer
	printMediaList(&output, "thread-1", message)
	rendered := output.String()
	for _, want := range []string{
		"Thread: thread-1", "Message: message-1", "Media: 3", "#0", "image", "640x480",
		"fbid-1", "url:", "#1", "video", "12000 ms", "#2", "view-once (viewed)",
		"not downloadable", "Tip:",
	} {
		if !strings.Contains(rendered, want) {
			t.Errorf("output does not contain %q:\n%s", want, rendered)
		}
	}
}

func TestPrintMediaListViewOnceOnly(t *testing.T) {
	message := &igcore.MessageView{
		ID:         "message-1",
		Kind:       "image",
		MediaCount: 1,
		Media: []igcore.MediaView{
			{Type: "image", ViewOnce: true, ViewMode: "viewed"},
		},
	}

	var output bytes.Buffer
	printMediaList(&output, "thread-1", message)
	rendered := output.String()
	if strings.Contains(rendered, "Tip:") {
		t.Errorf("view-once-only output offered a download tip:\n%s", rendered)
	}
	if !strings.Contains(rendered, "View-once attachments can only be opened in the Instagram app.") {
		t.Errorf("view-once-only output lacks the notice:\n%s", rendered)
	}
}

func TestPrintDownloadResult(t *testing.T) {
	result := &igcore.DownloadResult{
		ProtocolVersion: "test",
		ThreadID:        "thread-1",
		MessageID:       "message-1",
		PartIndex:       0,
		Type:            "image",
		AttachmentFBID:  "fbid-1",
		MimeType:        "image/png",
		Path:            "/tmp/photo.png",
		SizeBytes:       1234,
	}

	var output bytes.Buffer
	printDownloadResult(&output, result)
	rendered := output.String()
	for _, want := range []string{"Downloaded media", "thread-1", "message-1", "part: 0 (image)", "fbid-1", "/tmp/photo.png", "image/png", "1234 bytes"} {
		if !strings.Contains(rendered, want) {
			t.Errorf("output does not contain %q:\n%s", want, rendered)
		}
	}
}

func TestRunMediaValidation(t *testing.T) {
	const fakeCookies = "sessionid=fake; csrftoken=fake; ds_user_id=1"

	t.Run("missing arguments", func(t *testing.T) {
		var stdout, stderr bytes.Buffer
		err := runMedia(nil, &stdout, &stderr)
		if err == nil || !strings.Contains(err.Error(), "usage: igcli media") {
			t.Errorf("error = %v, want usage error", err)
		}
	})

	saveDir := t.TempDir()
	for _, test := range []struct {
		name string
		args []string
		want string
	}{
		{name: "empty thread", args: []string{"", "message-1", "--cookie-header", fakeCookies}, want: "thread ID is empty"},
		{name: "empty message", args: []string{"thread-1", "", "--cookie-header", fakeCookies}, want: "message ID is empty"},
		{name: "negative part", args: []string{"thread-1", "message-1", "--part", "-1", "--cookie-header", fakeCookies}, want: "--part must be zero or greater"},
		{name: "save is a directory", args: []string{"thread-1", "message-1", "--save", saveDir, "--cookie-header", fakeCookies}, want: "--save must be a file path"},
	} {
		t.Run(test.name, func(t *testing.T) {
			var stdout, stderr bytes.Buffer
			err := runMedia(test.args, &stdout, &stderr)
			if err == nil || !strings.Contains(err.Error(), test.want) {
				t.Errorf("error = %v, want %q", err, test.want)
			}
		})
	}
}

func TestPrintMediaSendResult(t *testing.T) {
	result := &igcore.MediaSendResult{
		ProtocolVersion:    "test",
		ThreadID:           "thread-1",
		OfflineThreadingID: "otid-1",
		AttachmentFBID:     "attachment-1",
		Filename:           "photo.png",
		MimeType:           "image/png",
		SizeBytes:          1234,
		MessageID:          "message-1",
		TimestampMS:        1_700_000_000_000,
	}

	var output bytes.Buffer
	printMediaSendResult(&output, result)
	rendered := output.String()
	for _, want := range []string{"Sent media", "thread-1", "message-1", "attachment-1", "photo.png", "image/png", "1234 bytes"} {
		if !strings.Contains(rendered, want) {
			t.Errorf("output does not contain %q:\n%s", want, rendered)
		}
	}
}

func TestRunSendMediaValidation(t *testing.T) {
	const fakeCookies = "sessionid=fake; csrftoken=fake; ds_user_id=1"

	t.Run("missing arguments", func(t *testing.T) {
		var stdout, stderr bytes.Buffer
		err := runSendMedia(nil, &stdout, &stderr)
		if err == nil || !strings.Contains(err.Error(), "usage: igcli send-media") {
			t.Errorf("error = %v, want usage error", err)
		}
	})

	for _, test := range []struct {
		name string
		args []string
		want string
	}{
		{name: "empty thread", args: []string{"", "photo.png", "--cookie-header", fakeCookies}, want: "thread ID is empty"},
		{name: "empty file", args: []string{"thread-1", "", "--cookie-header", fakeCookies}, want: "file path is empty"},
		{name: "missing file", args: []string{"thread-1", "/definitely/missing.png", "--cookie-header", fakeCookies}, want: "media file:"},
	} {
		t.Run(test.name, func(t *testing.T) {
			var stdout, stderr bytes.Buffer
			err := runSendMedia(test.args, &stdout, &stderr)
			if err == nil || !strings.Contains(err.Error(), test.want) {
				t.Errorf("error = %v, want %q", err, test.want)
			}
		})
	}
}

func TestPrintReactionResult(t *testing.T) {
	added := &igcore.ReactionResult{
		ProtocolVersion: "test",
		ThreadID:        "thread-1",
		MessageID:       "message-1",
		Emoji:           "❤",
		TimestampMS:     1_700_000_000_000,
	}
	var addedOutput bytes.Buffer
	printReactionResult(&addedOutput, added)
	for _, want := range []string{"Reaction added", "thread-1", "message-1", "❤"} {
		if !strings.Contains(addedOutput.String(), want) {
			t.Errorf("added output does not contain %q:\n%s", want, addedOutput.String())
		}
	}

	removed := &igcore.ReactionResult{
		ProtocolVersion: "test",
		ThreadID:        "thread-1",
		MessageID:       "message-1",
		Emoji:           "❤",
		Removed:         true,
	}
	var removedOutput bytes.Buffer
	printReactionResult(&removedOutput, removed)
	if !strings.Contains(removedOutput.String(), "Reaction removed") {
		t.Errorf("removed output = %q", removedOutput.String())
	}
}

func TestRunReactValidation(t *testing.T) {
	const fakeCookies = "sessionid=fake; csrftoken=fake; ds_user_id=1"

	t.Run("missing arguments", func(t *testing.T) {
		var stdout, stderr bytes.Buffer
		err := runReact(nil, &stdout, &stderr)
		if err == nil || !strings.Contains(err.Error(), "usage: igcli react") {
			t.Errorf("error = %v, want usage error", err)
		}
	})

	for _, test := range []struct {
		name string
		args []string
		want string
	}{
		{name: "empty thread", args: []string{"", "message-1", "❤", "--cookie-header", fakeCookies}, want: "thread ID is empty"},
		{name: "empty message", args: []string{"thread-1", "", "❤", "--cookie-header", fakeCookies}, want: "message ID is empty"},
		{name: "empty emoji", args: []string{"thread-1", "message-1", "", "--cookie-header", fakeCookies}, want: "emoji is empty"},
	} {
		t.Run(test.name, func(t *testing.T) {
			var stdout, stderr bytes.Buffer
			err := runReact(test.args, &stdout, &stderr)
			if err == nil || !strings.Contains(err.Error(), test.want) {
				t.Errorf("error = %v, want %q", err, test.want)
			}
		})
	}
}

func TestPrintMarkReadResult(t *testing.T) {
	result := &igcore.MarkReadResult{
		ProtocolVersion: "test",
		ThreadID:        "short-thread",
		LongThreadID:    "long-thread",
		MessageID:       "message-1",
		TimestampMS:     1_700_000_000_000,
		Validated:       true,
	}

	var output bytes.Buffer
	printMarkReadResult(&output, result)
	rendered := output.String()
	for _, want := range []string{"Marked read", "short-thread", "long-thread", "message-1", "validated: true"} {
		if !strings.Contains(rendered, want) {
			t.Errorf("output does not contain %q:\n%s", want, rendered)
		}
	}
}

func TestRunMarkReadValidation(t *testing.T) {
	t.Run("missing thread ID", func(t *testing.T) {
		var stdout, stderr bytes.Buffer
		err := runMarkRead(nil, &stdout, &stderr)
		if err == nil || !strings.Contains(err.Error(), "usage: igcli mark-read") {
			t.Errorf("error = %v, want usage error", err)
		}
	})

	t.Run("blank thread ID", func(t *testing.T) {
		var stdout, stderr bytes.Buffer
		err := runMarkRead([]string{"", "--cookie-header", "sessionid=fake; csrftoken=fake; ds_user_id=1"}, &stdout, &stderr)
		if err == nil || !strings.Contains(err.Error(), "thread ID is empty") {
			t.Errorf("error = %v, want empty thread ID error", err)
		}
	})
}

func TestRunTypingValidation(t *testing.T) {
	t.Run("missing thread ID", func(t *testing.T) {
		var stdout, stderr bytes.Buffer
		err := runTyping(nil, &stdout, &stderr)
		if err == nil || !strings.Contains(err.Error(), "usage: igcli typing") {
			t.Errorf("error = %v, want usage error", err)
		}
	})

	t.Run("blank thread ID", func(t *testing.T) {
		var stdout, stderr bytes.Buffer
		err := runTyping([]string{"", "--cookie-header", "sessionid=fake; csrftoken=fake; ds_user_id=1"}, &stdout, &stderr)
		if err == nil || !strings.Contains(err.Error(), "thread ID is empty") {
			t.Errorf("error = %v, want empty thread ID error", err)
		}
	})
}

func TestFormatEvent(t *testing.T) {
	message := &igcore.MessageView{
		ID:          "message-1",
		SenderFBID:  222,
		SenderName:  "Other Person",
		TimestampMS: 1_700_000_000_000,
		Kind:        "text",
		Text:        "hello",
	}

	tests := []struct {
		name  string
		event igcore.Event
		want  []string
	}{
		{
			name:  "connected",
			event: igcore.Event{Type: "connected", SeqID: 42},
			want:  []string{"connected (seq_id=42)"},
		},
		{
			name:  "new message",
			event: igcore.Event{Type: "message.new", ThreadID: "thread-1", Message: message},
			want:  []string{"[thread-1]", "Other Person", "hello", "[text]"},
		},
		{
			name:  "delete",
			event: igcore.Event{Type: "message.delete", ThreadID: "thread-1", Message: &igcore.MessageView{ID: "message-1"}},
			want:  []string{"deleted message-1"},
		},
		{
			name:  "reaction",
			event: igcore.Event{Type: "reaction.add", ThreadID: "thread-1", Reaction: "❤", Message: &igcore.MessageView{ID: "message-1"}},
			want:  []string{"reaction added ❤", "message-1"},
		},
		{
			name:  "typing",
			event: igcore.Event{Type: "typing", LongThreadID: "340282366841710301244259935533548984569", ParticipantIGID: 33979457068, ActivityStatus: 1},
			want:  []string{"[340282366841710301244259935533548984569]", "typing participant=33979457068"},
		},
		{
			name:  "stopped typing",
			event: igcore.Event{Type: "typing", LongThreadID: "thread-long-1", ParticipantIGID: 222},
			want:  []string{"stopped typing participant=222"},
		},
		{
			name:  "unknown",
			event: igcore.Event{Type: "unknown", ThreadID: "thread-1", RawType: "SlideUQPPFutureMutation"},
			want:  []string{"SlideUQPPFutureMutation"},
		},
		{
			name:  "thread rename",
			event: igcore.Event{Type: "thread.name", ThreadID: "group-1", ThreadTitle: "Design crew"},
			want:  []string{"[group-1]", "renamed thread", "Design crew"},
		},
		{
			name:  "thread image",
			event: igcore.Event{Type: "thread.image", ThreadID: "group-1", ThreadImageURL: "https://cdn.example.invalid/group.jpg"},
			want:  []string{"[group-1]", "thread image", "https://cdn.example.invalid/group.jpg"},
		},
	}

	for _, test := range tests {
		t.Run(test.name, func(t *testing.T) {
			rendered := formatEvent(test.event)
			for _, want := range test.want {
				if !strings.Contains(rendered, want) {
					t.Errorf("event %q = %q, missing %q", test.name, rendered, want)
				}
			}
		})
	}

	if rendered := formatEvent(igcore.Event{Type: "seq_id", SeqID: 42}); rendered != "" {
		t.Errorf("seq_id event rendered %q, want empty", rendered)
	}
}

func TestEventPrinterJSONFilter(t *testing.T) {
	var output bytes.Buffer
	printer := &eventPrinter{
		out:          &output,
		threadFilter: "thread-1",
		jsonOutput:   true,
	}

	printer.print(igcore.Event{Type: "connected", SeqID: 1})
	printer.print(igcore.Event{Type: "message.new", ThreadID: "thread-2"})
	printer.print(igcore.Event{Type: "message.new", ThreadID: "thread-1", Message: &igcore.MessageView{ID: "message-1"}})

	lines := strings.Split(strings.TrimSpace(output.String()), "\n")
	if len(lines) != 2 {
		t.Fatalf("lines = %d, want 2:\n%s", len(lines), output.String())
	}
	if !strings.Contains(lines[0], `"type":"connected"`) {
		t.Errorf("first line = %q", lines[0])
	}
	if !strings.Contains(lines[1], `"thread_id":"thread-1"`) {
		t.Errorf("second line = %q", lines[1])
	}
}

func TestRunSendValidation(t *testing.T) {
	const fakeCookies = "sessionid=fake; csrftoken=fake; ds_user_id=1"

	t.Run("blank text", func(t *testing.T) {
		var stdout, stderr bytes.Buffer
		err := runSend([]string{"thread-id", "", "--cookie-header", fakeCookies}, &stdout, &stderr)
		if err == nil || !strings.Contains(err.Error(), "text is required") {
			t.Errorf("error = %v, want text is required", err)
		}
	})

	t.Run("flags first", func(t *testing.T) {
		var stdout, stderr bytes.Buffer
		err := runSend([]string{"--cookie-header", fakeCookies, "thread-id", ""}, &stdout, &stderr)
		if err == nil || !strings.Contains(err.Error(), "text is required") {
			t.Errorf("error = %v, want text is required", err)
		}
	})

	t.Run("bad otid", func(t *testing.T) {
		var stdout, stderr bytes.Buffer
		err := runSend([]string{"thread-id", "hello", "--otid", "abc", "--cookie-header", fakeCookies}, &stdout, &stderr)
		if err == nil || !strings.Contains(err.Error(), "--otid must be a numeric") {
			t.Errorf("error = %v, want --otid validation", err)
		}
	})

	t.Run("negative retries", func(t *testing.T) {
		var stdout, stderr bytes.Buffer
		err := runSend([]string{"thread-id", "hello", "--retry", "-1", "--cookie-header", fakeCookies}, &stdout, &stderr)
		if err == nil || !strings.Contains(err.Error(), "--retry must be") {
			t.Errorf("error = %v, want retry validation", err)
		}
	})

	t.Run("overlong text", func(t *testing.T) {
		var stdout, stderr bytes.Buffer
		text := strings.Repeat("a", igcore.MaxTextLength+1)
		err := runSend([]string{"thread-id", text, "--cookie-header", fakeCookies}, &stdout, &stderr)
		if err == nil || !strings.Contains(err.Error(), "maximum is 1000") {
			t.Errorf("error = %v, want maximum length error", err)
		}
	})
}

func TestWarnIfCookieFileIsReadable(t *testing.T) {
	dir := t.TempDir()
	path := filepath.Join(dir, "cookies.json")
	if err := os.WriteFile(path, []byte("{}"), 0o644); err != nil {
		t.Fatal(err)
	}

	var warning bytes.Buffer
	warnIfCookieFileIsReadable(path, &warning)
	if !strings.Contains(warning.String(), "chmod 600") {
		t.Errorf("no permission warning for mode 0644: %q", warning.String())
	}

	if err := os.Chmod(path, 0o600); err != nil {
		t.Fatal(err)
	}
	warning.Reset()
	warnIfCookieFileIsReadable(path, &warning)
	if warning.Len() != 0 {
		t.Errorf("unexpected permission warning for mode 0600: %q", warning.String())
	}
}

func TestMembershipCommandValidation(t *testing.T) {
	var stdout, stderr bytes.Buffer
	if err := runAddMembers([]string{"thread-1"}, &stdout, &stderr); err == nil || !strings.Contains(err.Error(), "usage: igcli add-members") {
		t.Errorf("add-members missing user error = %v", err)
	}
	if err := runRemoveMember([]string{"thread-1"}, &stdout, &stderr); err == nil || !strings.Contains(err.Error(), "usage: igcli remove-member") {
		t.Errorf("remove-member missing user error = %v", err)
	}
	if err := runLeave([]string{}, &stdout, &stderr); err == nil || !strings.Contains(err.Error(), "usage: igcli leave") {
		t.Errorf("leave missing thread error = %v", err)
	}
	if err := runDeleteThread([]string{}, &stdout, &stderr); err == nil || !strings.Contains(err.Error(), "usage: igcli delete-thread") {
		t.Errorf("delete-thread missing thread error = %v", err)
	}
	if err := runDeleteThread([]string{"  ", "--cookie-header", "sessionid=a; csrftoken=b; ds_user_id=1"}, &stdout, &stderr); err == nil || !strings.Contains(err.Error(), "thread ID is empty") {
		t.Errorf("delete-thread blank thread error = %v", err)
	}
	if err := runAcceptRequest([]string{}, &stdout, &stderr); err == nil || !strings.Contains(err.Error(), "usage: igcli accept-request") {
		t.Errorf("accept-request missing thread error = %v", err)
	}
	if err := runAcceptRequest([]string{"  ", "--cookie-header", "sessionid=a; csrftoken=b; ds_user_id=1"}, &stdout, &stderr); err == nil || !strings.Contains(err.Error(), "thread ID is empty") {
		t.Errorf("accept-request blank thread error = %v", err)
	}
}

func TestPrintCreateGroupResult(t *testing.T) {
	result := &igcore.CreateGroupResult{
		ProtocolVersion:    "test",
		ThreadID:           "group-1",
		ThreadFBID:         "7001",
		ThreadTitle:        "Design crew",
		RecipientFBIDs:     []string{"2001", "2002"},
		OfflineThreadingID: "otid-group-1",
		Participants:       []igcore.ParticipantView{{IGID: "2001"}, {IGID: "2002"}},
	}
	var output bytes.Buffer
	printCreateGroupResult(&output, result)
	rendered := output.String()
	for _, want := range []string{
		"Created group",
		"thread: group-1",
		"thread fbid: 7001",
		"title: Design crew",
		"recipients: 2001, 2002",
		"participants: 2",
		"otid: otid-group-1",
	} {
		if !strings.Contains(rendered, want) {
			t.Errorf("output does not contain %q:\n%s", want, rendered)
		}
	}

	failed := &igcore.CreateGroupResult{ThreadID: "7001", ThreadFBID: "7001", TitleError: "rename rejected"}
	output.Reset()
	printCreateGroupResult(&output, failed)
	if !strings.Contains(output.String(), "title update failed: rename rejected") {
		t.Errorf("title failure not printed:\n%s", output.String())
	}

	unnamed := &igcore.CreateGroupResult{
		ThreadID:       "7010",
		ThreadFBID:     "7001",
		RecipientFBIDs: []string{"2001", "2002"},
		Participants:   []igcore.ParticipantView{{IGID: "2001"}, {IGID: "2002"}},
	}
	output.Reset()
	printCreateGroupResult(&output, unnamed)
	if strings.Contains(output.String(), "did not appear") {
		t.Errorf("resolved unnamed group printed the missing-thread note:\n%s", output.String())
	}

	unresolved := &igcore.CreateGroupResult{
		ThreadID:       "7001",
		ThreadFBID:     "7001",
		RecipientFBIDs: []string{"2001", "2002"},
	}
	output.Reset()
	printCreateGroupResult(&output, unresolved)
	if !strings.Contains(output.String(), "did not appear") {
		t.Errorf("unresolved group did not print the missing-thread note:\n%s", output.String())
	}
}

func TestPrintGroupActionResults(t *testing.T) {
	var output bytes.Buffer

	printEditGroupTitleResult(&output, &igcore.EditGroupTitleResult{ThreadID: "group-1", Title: "Design crew"})
	for _, want := range []string{"Group title updated", "thread: group-1", "title: Design crew"} {
		if !strings.Contains(output.String(), want) {
			t.Errorf("title output does not contain %q:\n%s", want, output.String())
		}
	}

	output.Reset()
	printEditGroupAvatarResult(&output, &igcore.EditGroupAvatarResult{ThreadID: "group-1"})
	if !strings.Contains(output.String(), "Group avatar updated") || !strings.Contains(output.String(), "thread: group-1") {
		t.Errorf("avatar output = %q", output.String())
	}

	output.Reset()
	printRemoveGroupAvatarResult(&output, &igcore.RemoveGroupAvatarResult{ThreadID: "group-1"})
	if !strings.Contains(output.String(), "Group avatar removed") {
		t.Errorf("remove avatar output = %q", output.String())
	}

	output.Reset()
	printAddAdminsResult(&output, &igcore.AddAdminsResult{
		ThreadID:       "group-1",
		AddedUserIGIDs: []string{"2001", "2002"},
		AdminUserIDs:   []string{"2001", "2002", "2003"},
	})
	for _, want := range []string{"Admins added", "added: 2001, 2002", "admins: 2001, 2002, 2003"} {
		if !strings.Contains(output.String(), want) {
			t.Errorf("add admins output does not contain %q:\n%s", want, output.String())
		}
	}

	output.Reset()
	printRemoveAdminsResult(&output, &igcore.RemoveAdminsResult{
		ThreadID:         "group-1",
		RemovedUserIGIDs: []string{"2002"},
	})
	for _, want := range []string{"Admins removed", "removed: 2002"} {
		if !strings.Contains(output.String(), want) {
			t.Errorf("remove admins output does not contain %q:\n%s", want, output.String())
		}
	}
}

func TestGroupCommandValidation(t *testing.T) {
	const fakeCookies = "sessionid=fake; csrftoken=fake; ds_user_id=1"
	missingFile := filepath.Join(t.TempDir(), "missing.png")

	for _, test := range []struct {
		name string
		run  func([]string, io.Writer, io.Writer) error
		args []string
		want string
	}{
		{name: "create group usage", run: runCreateGroup, want: "usage: igcli create-group"},
		{name: "create group one recipient", run: runCreateGroup, args: []string{"2001", "--cookie-header", fakeCookies}, want: "at least 2 recipients"},
		{name: "create group bad otid", run: runCreateGroup, args: []string{"2001", "2002", "--otid", "abc", "--cookie-header", fakeCookies}, want: "--otid must be a numeric offline threading ID"},
		{name: "create group blank title", run: runCreateGroup, args: []string{"2001", "2002", "--title", "  ", "--cookie-header", fakeCookies}, want: "title is required"},
		{name: "edit title usage", run: runEditTitle, args: []string{"group-1"}, want: "usage: igcli edit-title"},
		{name: "edit title empty thread", run: runEditTitle, args: []string{"", "Design crew"}, want: "thread ID is empty"},
		{name: "edit title empty title", run: runEditTitle, args: []string{"group-1", "  "}, want: "title is required"},
		{name: "edit avatar usage", run: runEditAvatar, args: []string{"group-1"}, want: "usage: igcli edit-avatar"},
		{name: "edit avatar missing file", run: runEditAvatar, args: []string{"group-1", missingFile}, want: "avatar file"},
		{name: "remove avatar usage", run: runRemoveAvatar, want: "usage: igcli remove-avatar"},
		{name: "remove avatar empty thread", run: runRemoveAvatar, args: []string{" "}, want: "thread ID is empty"},
		{name: "add admins usage", run: runAddAdmins, args: []string{"group-1"}, want: "usage: igcli add-admins"},
		{name: "remove admins usage", run: runRemoveAdmins, args: []string{"group-1"}, want: "usage: igcli remove-admins"},
	} {
		t.Run(test.name, func(t *testing.T) {
			var stdout, stderr bytes.Buffer
			err := test.run(test.args, &stdout, &stderr)
			if err == nil || !strings.Contains(err.Error(), test.want) {
				t.Errorf("error = %v, want %q", err, test.want)
			}
		})
	}
}

func TestWriteSyncStateFilePermissionsAndFormatEvent(t *testing.T) {
	path := filepath.Join(t.TempDir(), "nested", "watch-state.json")
	if err := writeSyncStateFile(path, []byte(`{"version":1,"seq_id":42}`)); err != nil {
		t.Fatalf("writeSyncStateFile: %v", err)
	}
	info, err := os.Stat(path)
	if err != nil {
		t.Fatalf("stat: %v", err)
	}
	if got := info.Mode().Perm(); got != 0o600 {
		t.Errorf("permissions = %o, want 0600", got)
	}
	if line := formatEvent(igcore.Event{Type: "sync.state", SeqID: 42}); line != "" {
		t.Errorf("formatEvent(sync.state) = %q, want empty", line)
	}
}
