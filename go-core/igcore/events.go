package igcore

import (
	"errors"
	"strings"
	"time"

	"go.mau.fi/mautrix-meta/pkg/instameow/slidetypes"
)

// Event is the small, normalized subset of protocol events exposed to callers.
// Message text is included; callers must treat it as sensitive.
type Event struct {
	Type               string            `json:"type"`
	ThreadID           string            `json:"thread_id,omitempty"`
	SeqID              int64             `json:"seq_id,omitempty"`
	FailureCount       int               `json:"failure_count,omitempty"`
	Error              string            `json:"error,omitempty"`
	RawType            string            `json:"raw_type,omitempty"`
	Reaction           string            `json:"reaction,omitempty"`
	ParticipantFBID    int64             `json:"participant_fbid,omitempty"`
	ParticipantIGID    int64             `json:"participant_ig_id,omitempty"`
	FromViewer         bool              `json:"from_viewer,omitempty"`
	TimestampMS        int64             `json:"timestamp_ms,omitempty"`
	ActivityStatus     int               `json:"activity_status,omitempty"`
	PresenceStatus     int               `json:"presence_status,omitempty"`
	LastActiveSeconds  int64             `json:"last_active_seconds,omitempty"`
	LongThreadID       string            `json:"long_thread_id,omitempty"`
	PinnedMessageIDs   []string          `json:"pinned_message_ids,omitempty"`
	UnpinnedMessageIDs []string          `json:"unpinned_message_ids,omitempty"`
	Participants       []ParticipantView `json:"participants,omitempty"`
	AdminUserIDs       []string          `json:"admin_user_ids,omitempty"`
	ThreadTitle        string            `json:"thread_title,omitempty"`
	ThreadImageURL     string            `json:"thread_image_url,omitempty"`
	IsMuted            *bool             `json:"is_muted,omitempty"`
	IsPinned           *bool             `json:"is_pinned,omitempty"`
	Folder             string            `json:"folder,omitempty"`
	IGInboxFolder      string            `json:"ig_inbox_folder,omitempty"`
	Message            *MessageView      `json:"message,omitempty"`
}

func (c *Client) handleEvent(event slidetypes.ClientEvent) error {
	// Update internal sync state even when no caller is listening for events.
	switch event := event.(type) {
	case *slidetypes.ReconnectionStateUpdate:
		c.mu.Lock()
		c.reconnectionState = cloneBytes(event.State)
		c.mu.Unlock()
		// DumpState contains bootstrap tokens; emit only a token-free signal.
		c.emitSyncStateEvent()
		return nil
	case *slidetypes.Connected:
		c.mu.Lock()
		c.loadedFromCache = false
		if c.seqID == 0 && event.SubscribedSeqID > 0 {
			c.seqID = event.SubscribedSeqID
			c.seqIDTS = time.Now()
		}
		c.mu.Unlock()
	case *slidetypes.SeqIDUpdate:
		c.recordSeqID(event.SeqID, event.Timestamp)
	case *slidetypes.ResnapshotRequired:
		c.mu.Lock()
		c.seqID = 0
		c.seqIDTS = time.Time{}
		c.loadedFromCache = false
		c.bootstrapped = false
		c.mu.Unlock()
	case *slidetypes.Disconnected:
		// A Disconnected with FailureCount == 0 means the stream had already
		// subscribed before it dropped. instameow reconnects those immediately,
		// so feed the watchdog even when no caller is listening for events.
		if event.FailureCount == 0 && c.flap != nil {
			c.flap.recordDrop()
		}
		var bailOut bool
		if event.FailureCount >= cachedStateMaxConnectFailures {
			c.mu.Lock()
			if c.loadedFromCache {
				c.loadedFromCache = false
				c.reconnectionState = nil
				c.bootstrapped = false
				bailOut = true
			}
			c.mu.Unlock()
		}
		if c.onEvent != nil {
			c.onEvent(Event{
				Type:         "disconnected",
				FailureCount: event.FailureCount,
				Error:        errorString(event.Error),
			})
		}
		if bailOut {
			return errors.New("cached reconnection state failed to connect")
		}
		return nil
	}

	if c.onEvent == nil {
		return nil
	}

	switch event := event.(type) {
	case *slidetypes.Connected:
		c.onEvent(Event{
			Type:  "connected",
			SeqID: event.SubscribedSeqID,
		})
	case *slidetypes.ResnapshotRequired:
		c.onEvent(Event{Type: "resnapshot"})
	case *slidetypes.SeqIDUpdate:
		var tsMS int64
		if !event.Timestamp.IsZero() {
			tsMS = event.Timestamp.UnixMilli()
		}
		c.onEvent(Event{
			Type:        "seq_id",
			SeqID:       event.SeqID,
			TimestampMS: tsMS,
		})
	case *slidetypes.AuthError:
		c.onEvent(Event{
			Type:  "auth.error",
			Error: errorString(event.Error),
		})
	case *slidetypes.TypingNotification:
		c.handleTyping(event)
	case *slidetypes.Delta:
		c.handleDelta(event)
	}
	return nil
}

// handleTyping reports a typing signal from the streamcontroller socket.
// activity_status is 1 while the sender is typing and 0 when they stopped.
//
// The socket addresses the thread by its long thread ID and names the sender by
// IG user ID, so neither field can be filled from ThreadID/ParticipantFBID.
func (c *Client) handleTyping(typing *slidetypes.TypingNotification) {
	event := Event{
		Type:            "typing",
		LongThreadID:    typing.ThreadID,
		ParticipantIGID: typing.SenderID,
		ActivityStatus:  typing.ActivityStatus,
	}
	if !typing.Timestamp.IsZero() {
		event.TimestampMS = typing.Timestamp.Time.UnixMilli()
	}

	c.onEvent(event)
}

func (c *Client) handleDelta(delta *slidetypes.Delta) {
	event := Event{
		Type:     "delta",
		ThreadID: delta.ThreadIGID,
		SeqID:    delta.UQSeqID,
		RawType:  delta.TypeName,
	}

	switch data := delta.Data.(type) {
	case *slidetypes.NewMessageEvent:
		event.Type = "message.new"
		c.attachMessage(&event, data.Message)
	case *slidetypes.AdminMessageEvent:
		event.Type = "message.admin"
		c.attachMessage(&event, data.Message)
	case *slidetypes.EditMessageEvent:
		event.Type = "message.edit"
		event.Message = &MessageView{
			ID:   data.MessageID,
			Text: firstNonEmpty(data.TextBody, data.IGDSnippet),
		}
		if !data.SlideEditHistoryEntry.TimestampMS.IsZero() {
			event.TimestampMS = data.SlideEditHistoryEntry.TimestampMS.UnixMilli()
		}
	case *slidetypes.DeleteMessageEvent:
		event.Type = "message.delete"
		event.Message = &MessageView{ID: data.MessageID}
	case *slidetypes.PinMessageEvent:
		event.Type = "message.pin"
		event.PinnedMessageIDs = data.PinnedMessages
		event.UnpinnedMessageIDs = data.UnpinnedMessages
	case *slidetypes.CreateReactionEvent:
		event.Type = "reaction.add"
		event.Message = &MessageView{ID: data.MessageID}
		event.Reaction = data.Reaction.Reaction
		c.attachReaction(&event, data.Reaction)
	case *slidetypes.DeleteReactionEvent:
		event.Type = "reaction.remove"
		event.Message = &MessageView{ID: data.MessageID}
		event.Reaction = data.Reaction.Reaction
		c.attachReaction(&event, data.Reaction)
	case *slidetypes.MarkReadEvent:
		event.Type = "mark.read"
		if !data.ReadTimestampMS.IsZero() {
			event.TimestampMS = data.ReadTimestampMS.UnixMilli()
		}
	case *slidetypes.MarkUnreadEvent:
		event.Type = "mark.unread"
	case *slidetypes.ReadReceiptEvent:
		event.Type = "read.receipt"
		event.ParticipantFBID = data.ReadReceipt.ParticipantFBID
		c.mu.Lock()
		ownFBID := c.ownFBID
		c.mu.Unlock()
		event.FromViewer = ownFBID != 0 && event.ParticipantFBID == ownFBID
		if !data.ReadReceipt.WatermarkTimestampMS.IsZero() {
			event.TimestampMS = data.ReadReceipt.WatermarkTimestampMS.UnixMilli()
		}
	case *slidetypes.ParticipantJoinEvent:
		event.Type = "member.join"
		c.attachMessage(&event, data.Message)
		if data.Thread.AsIGDirectThread != nil {
			event.ThreadTitle = data.Thread.AsIGDirectThread.ThreadTitle
			c.mu.Lock()
			ownFBID := c.ownFBID
			c.mu.Unlock()
			users := data.Thread.AsIGDirectThread.Users
			if len(users) > 0 {
				event.Participants = make([]ParticipantView, 0, len(users))
				for _, user := range users {
					if user == nil {
						continue
					}
					event.Participants = append(event.Participants, ParticipantView{
						IGID:      user.ID,
						FBID:      user.InteropMessagingUserFBID,
						Username:  user.Username,
						Name:      user.FullName,
						AvatarURL: user.ProfilePicURL,
						IsViewer:  ownFBID != 0 && user.InteropMessagingUserFBID == ownFBID,
					})
				}
			}
		}
	case *slidetypes.ParticipantLeaveEvent:
		event.Type = "member.leave"
		c.attachMessage(&event, data.Message)
		event.ParticipantFBID = data.LeftParticipantFBID
		c.mu.Lock()
		ownFBID := c.ownFBID
		c.mu.Unlock()
		event.FromViewer = (ownFBID != 0 && data.LeftParticipantFBID == ownFBID) ||
			(data.ViewerFBID != 0 && data.LeftParticipantFBID == data.ViewerFBID)
		if data.Thread.AsIGDirectThread != nil {
			event.ThreadTitle = data.Thread.AsIGDirectThread.ThreadTitle
		}
	case *slidetypes.AdminChangeEvent:
		event.Type = "admin.change"
		event.AdminUserIDs = normalizeStringIDs(data.AdminIGIDs)
	case *slidetypes.UpdateThreadNameEvent:
		event.Type = "thread.name"
		c.attachMessage(&event, data.Message)
		event.ThreadTitle = data.ThreadName
	case *slidetypes.UpdateThreadImageEvent:
		event.Type = "thread.image"
		c.attachMessage(&event, data.Message)
		event.ThreadImageURL = strings.TrimSpace(data.ThreadImage.URI)
	case *slidetypes.MuteThreadEvent:
		event.Type = "thread.mute"
		muted := data.IsMutedNow
		event.IsMuted = &muted
	case *slidetypes.PinThreadEvent:
		event.Type = "thread.pin"
		pinned := data.IsPinned
		event.IsPinned = &pinned
	case *slidetypes.DeleteThreadEvent:
		event.Type = "thread.delete"
	case *slidetypes.UpdateThreadFolderEvent:
		event.Type = "thread.folder"
		event.Folder = strings.TrimSpace(data.Folder)
		event.IGInboxFolder = strings.TrimSpace(data.IGInboxFolder)
	case slidetypes.UnknownEvent:
		event.Type = "unknown"
	case slidetypes.IgnoredEvent:
		return
	}

	c.onEvent(event)
}

func (c *Client) attachMessage(event *Event, message *slidetypes.Message) {
	if message == nil {
		return
	}
	event.Message = c.messageView(message)
	if message.ThreadFBID != "" {
		event.ThreadID = message.ThreadFBID
	}
	if !message.TimestampMS.IsZero() {
		event.TimestampMS = message.TimestampMS.UnixMilli()
	}
}

// attachReaction records who reacted. Clients need the sender to replace that
// person's previous reaction and to ignore their own optimistic echo.
func (c *Client) attachReaction(event *Event, reaction slidetypes.Reaction) {
	event.ParticipantFBID = reaction.SenderFBID

	c.mu.Lock()
	ownFBID := c.ownFBID
	c.mu.Unlock()
	event.FromViewer = ownFBID != 0 && reaction.SenderFBID == ownFBID

	if !reaction.ReactionTimestampMS.IsZero() {
		event.TimestampMS = reaction.ReactionTimestampMS.UnixMilli()
	}
}

func (c *Client) messageView(message *slidetypes.Message) *MessageView {
	c.mu.Lock()
	ownFBID := c.ownFBID
	c.mu.Unlock()

	view := newMessageView(message, ownFBID, nil)
	return &view
}

func errorString(err error) string {
	if err == nil {
		return ""
	}
	return err.Error()
}

func firstNonEmpty(values ...string) string {
	for _, value := range values {
		if value != "" {
			return value
		}
	}
	return ""
}
