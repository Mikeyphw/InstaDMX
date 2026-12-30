// Package mobile exposes a JSON-only, gomobile-friendly wrapper around igcore.
// Request methods run with their own timeout; StartWatch streams JSON events on
// a callback until StopWatch. ExportCookiesJSON and ExportSyncStateJSON are the
// only methods that return sensitive session material, for encrypted
// persistence; bootstrap tokens are never emitted in watch events.
package mobile

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"strings"
	"sync"
	"time"

	"github.com/rs/zerolog"

	"github.com/goldrift/instadm/go-core/igcore"
)

// WatchCallback receives normalized event JSON from StartWatch. Callbacks run
// on a Go-owned thread, so implementations must not block for long.
type WatchCallback interface {
	OnEvent(eventJSON string)
}

type Client struct {
	inner *igcore.Client

	watchMu      sync.Mutex
	watchCancel  context.CancelFunc
	watchDone    chan struct{}
	watchHandler WatchCallback
}

// New creates a client from the same cookie JSON/header formats as the CLI.
func New(cookiesJSON string) (*Client, error) {
	cookies, err := igcore.ParseCookies([]byte(cookiesJSON))
	if err != nil {
		return nil, err
	}

	client := &Client{}
	inner, err := igcore.New(cookies, igcore.Options{
		LogLevel:  zerolog.WarnLevel,
		LogOutput: os.Stderr,
		OnEvent:   client.handleEvent,
	})
	if err != nil {
		return nil, err
	}
	client.inner = inner
	return client, nil
}

// handleEvent forwards protocol events to the active watch callback. The
// callback is nil between StopWatch and the next StartWatch.
func (c *Client) handleEvent(event igcore.Event) {
	c.watchMu.Lock()
	callback := c.watchHandler
	c.watchMu.Unlock()
	if callback == nil {
		return
	}
	emitWatchEvent(callback, event)
}

// ExportCookiesJSON returns the current cookie jar as flat JSON. The app uses
// this to persist cookies that Instagram rotated during a request.
func (c *Client) ExportCookiesJSON() (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	return client.ExportCookiesJSON()
}

// LoadSyncStateJSON restores a previously exported realtime sync cursor and
// cached reconnection configs before StartWatch.
func (c *Client) LoadSyncStateJSON(stateJSON string) error {
	client, err := c.client()
	if err != nil {
		return err
	}
	return client.LoadSyncState([]byte(stateJSON))
}

// ExportSyncStateJSON returns the current seq_id and cached reconnection state
// as JSON for encrypted persistence across restarts.
func (c *Client) ExportSyncStateJSON() (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	data, err := client.ExportSyncState()
	if err != nil {
		return "", err
	}
	return string(data), nil
}

func Version() string {
	return igcore.ProtocolVersion
}

func UserAgent() string {
	return igcore.UserAgent
}

// StartWatch connects to DGW and delivers normalized event JSON to callback
// until StopWatch or Close. It returns after the watch goroutine starts; the
// caller should keep the callback object alive until StopWatch returns.
func (c *Client) StartWatch(callback WatchCallback) error {
	if c == nil || c.inner == nil {
		return errors.New("client is not initialized")
	}
	if callback == nil {
		return errors.New("watch callback is required")
	}

	c.watchMu.Lock()
	if c.watchCancel != nil {
		c.watchMu.Unlock()
		return errors.New("watch is already running")
	}
	ctx, cancel := context.WithCancel(context.Background())
	done := make(chan struct{})
	c.watchCancel = cancel
	c.watchDone = done
	c.watchHandler = callback
	c.watchMu.Unlock()

	go func() {
		defer close(done)

		err := c.inner.Watch(ctx)

		c.watchMu.Lock()
		if c.watchDone == done {
			c.watchCancel = nil
			c.watchDone = nil
			c.watchHandler = nil
		}
		c.watchMu.Unlock()

		if err != nil && ctx.Err() == nil {
			emitWatchEvent(callback, igcore.Event{
				Type:  "watch.error",
				Error: err.Error(),
			})
		}
	}()

	return nil
}

// StopWatch cancels the watch and waits briefly for the socket loop to exit.
// It is safe to call more than once.
func (c *Client) StopWatch() {
	if c == nil {
		return
	}

	c.watchMu.Lock()
	cancel := c.watchCancel
	done := c.watchDone
	c.watchCancel = nil
	c.watchDone = nil
	c.watchHandler = nil
	c.watchMu.Unlock()

	if cancel != nil {
		cancel()
	}
	if done != nil {
		select {
		case <-done:
		case <-time.After(3 * time.Second):
		}
	}
}

func (c *Client) Close() {
	if c == nil {
		return
	}
	c.StopWatch()
	if c.inner != nil {
		c.inner.Close()
	}
}

func emitWatchEvent(callback WatchCallback, event igcore.Event) {
	data, err := json.Marshal(event)
	if err != nil {
		return
	}
	callback.OnEvent(string(data))
}

func (c *Client) MailboxJSON(limit int32, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	view, err := client.LoadMailbox(ctx, int(limit))
	if err != nil {
		return "", err
	}
	return encode(view)
}

func (c *Client) MailboxPageJSON(cursor string, limit int32, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	page, err := client.LoadMailboxPage(ctx, cursor, int(limit))
	if err != nil {
		return "", err
	}
	return encode(page)
}

func (c *Client) FolderPageJSON(folder, cursor string, limit int32, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	page, err := client.LoadFolderPage(ctx, folder, cursor, int(limit))
	if err != nil {
		return "", err
	}
	return encode(page)
}

func (c *Client) SearchUsersJSON(query string, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	view, err := client.SearchUsers(ctx, query)
	if err != nil {
		return "", err
	}
	return encode(view)
}

func (c *Client) ProfileJSON(igid string, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	view, err := client.GetProfile(ctx, igid)
	if err != nil {
		return "", err
	}
	return encode(view)
}

func (c *Client) BlockUserJSON(igid string, blocked bool, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	result, err := client.SetUserBlocked(ctx, igid, blocked)
	if err != nil {
		return "", err
	}
	return encode(result)
}

func (c *Client) NotesTrayJSON(timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	view, err := client.GetNotesTray(ctx)
	if err != nil {
		return "", err
	}
	return encode(view)
}

func (c *Client) CreateNoteJSON(text string, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	note, err := client.CreateNote(ctx, text)
	if err != nil {
		return "", err
	}
	return encode(note)
}

func (c *Client) DeleteNoteJSON(trayItemID string, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	result, err := client.DeleteNote(ctx, trayItemID)
	if err != nil {
		return "", err
	}
	return encode(result)
}

func (c *Client) ReplyNoteJSON(trayItemID, otherUserIGID, text string, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	result, err := client.ReplyToNote(ctx, trayItemID, otherUserIGID, text)
	if err != nil {
		return "", err
	}
	return encode(result)
}

func (c *Client) ChatThemesJSON(threadFBID string, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	view, err := client.GetChatThemes(ctx, threadFBID)
	if err != nil {
		return "", err
	}
	return encode(view)
}

func (c *Client) SetChatThemeJSON(threadIGID, themeID string, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	result, err := client.SetChatTheme(ctx, threadIGID, themeID)
	if err != nil {
		return "", err
	}
	return encode(result)
}

func (c *Client) ClearChatThemeJSON(threadIGID string, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	result, err := client.ClearChatTheme(ctx, threadIGID)
	if err != nil {
		return "", err
	}
	return encode(result)
}

func (c *Client) TranscribeAudioJSON(attachmentFBID string, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	view, err := client.TranscribeAudio(ctx, attachmentFBID)
	if err != nil {
		return "", err
	}
	return encode(view)
}

func (c *Client) ThreadJSON(threadID string, limit int32, afterCursor string, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	if afterCursor != "" {
		page, err := client.LoadOlderMessages(ctx, threadID, afterCursor, int(limit))
		if err != nil {
			return "", err
		}
		return encode(page)
	}
	detail, err := client.LoadThread(ctx, threadID, int(limit))
	if err != nil {
		return "", err
	}
	return encode(detail)
}

func (c *Client) SendTextJSON(threadID, text, replyTo, otid string, timeoutSeconds int32) (string, error) {
	return c.SendTextWithMentionsJSON(threadID, text, replyTo, otid, "", timeoutSeconds)
}

func (c *Client) SendTextWithMentionsJSON(threadID, text, replyTo, otid, mentionsJSON string, timeoutSeconds int32) (string, error) {
	return c.SendTextForwardedJSON(threadID, text, replyTo, otid, mentionsJSON, "", false, timeoutSeconds)
}

func (c *Client) SendTextForwardedJSON(threadID, text, replyTo, otid, mentionsJSON, forwardedFromThreadID string, forwardedFromOwn bool, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	var mentions []igcore.MentionInput
	if trimmed := strings.TrimSpace(mentionsJSON); trimmed != "" {
		if err := json.Unmarshal([]byte(trimmed), &mentions); err != nil {
			return "", fmt.Errorf("parse mentions: %w", err)
		}
	}
	var forward *igcore.ForwardInfo
	if src := strings.TrimSpace(forwardedFromThreadID); src != "" {
		forward = &igcore.ForwardInfo{
			SourceThreadID: src,
			FromOwnMessage: forwardedFromOwn,
		}
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	result, err := client.SendTextForwarded(ctx, threadID, text, replyTo, otid, mentions, forward)
	if err != nil {
		return "", err
	}
	return encode(result)
}

func (c *Client) SendNewDMJSON(recipientFBID, text, otid string, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	result, err := client.SendNewDM(ctx, recipientFBID, text, otid)
	if err != nil {
		return "", err
	}
	return encode(result)
}

func (c *Client) EditJSON(threadID, messageID, text, otid string, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	result, err := client.EditText(ctx, threadID, messageID, text, otid)
	if err != nil {
		return "", err
	}
	return encode(result)
}

func (c *Client) UnsendJSON(threadID, messageID string, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	result, err := client.UnsendMessage(ctx, threadID, messageID)
	if err != nil {
		return "", err
	}
	return encode(result)
}

func (c *Client) MuteJSON(threadID string, muteSeconds int32, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	result, err := client.SetMuted(ctx, threadID, int(muteSeconds))
	if err != nil {
		return "", err
	}
	return encode(result)
}

func (c *Client) PinJSON(threadID string, pin bool, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	result, err := client.SetPinned(ctx, threadID, pin)
	if err != nil {
		return "", err
	}
	return encode(result)
}

// SetTypingJSON signals typing in a thread. It needs a running StartWatch
// connection on this client, because the socket that carries the signal lives
// there; the mqttbypass socket opens on the first call.
func (c *Client) SetTypingJSON(threadID string, typing bool, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	if err := client.SetTyping(ctx, threadID, typing); err != nil {
		return "", err
	}
	return encode(&igcore.TypingResult{
		ProtocolVersion: igcore.ProtocolVersion,
		ThreadID:        threadID,
		Typing:          typing,
	})
}

// RequestPresenceJSON registers FBIDs for presence updates. Updates arrive
// as "presence" watch events once StartWatch is running.
func (c *Client) RequestPresenceJSON(fbidsJSON string, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	var fbids []int64
	if err := json.Unmarshal([]byte(strings.TrimSpace(fbidsJSON)), &fbids); err != nil {
		return "", fmt.Errorf("parse presence FBIDs: %w", err)
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	requested, err := client.RequestPresence(ctx, fbids)
	if err != nil {
		return "", err
	}
	return encode(&igcore.PresenceRequestResult{
		ProtocolVersion: igcore.ProtocolVersion,
		Requested:       requested,
	})
}

// SetPresenceActiveJSON sets whether this client reports itself as active and
// foregrounded on the presence stream.
func (c *Client) SetPresenceActiveJSON(active bool, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	if err := client.SetPresenceActive(ctx, active); err != nil {
		return "", err
	}
	return encode(&igcore.PresenceActiveResult{
		ProtocolVersion: igcore.ProtocolVersion,
		Active:          active,
	})
}

func (c *Client) SendMediaJSON(threadID, filename, mimeType string, data []byte, replyTo, otid string, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	result, err := client.SendMediaBytes(ctx, threadID, filename, mimeType, data, replyTo, otid)
	if err != nil {
		return "", err
	}
	return encode(result)
}

func (c *Client) SendMediaPathJSON(threadID, filePath, filename, mimeType, replyTo, otid string, timeoutSeconds int32) (string, error) {
	return c.SendMediaPathForwardedJSON(threadID, filePath, filename, mimeType, replyTo, otid, "", false, timeoutSeconds)
}

func (c *Client) SendMediaPathForwardedJSON(threadID, filePath, filename, mimeType, replyTo, otid, forwardedFromThreadID string, forwardedFromOwn bool, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	var forward *igcore.ForwardInfo
	if src := strings.TrimSpace(forwardedFromThreadID); src != "" {
		forward = &igcore.ForwardInfo{
			SourceThreadID: src,
			FromOwnMessage: forwardedFromOwn,
		}
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	result, err := client.SendMediaFileForwarded(ctx, threadID, filePath, filename, mimeType, replyTo, otid, forward)
	if err != nil {
		return "", err
	}
	return encode(result)
}

func (c *Client) SendVoiceJSON(threadID, filename, mimeType string, data []byte, waveformJSON, replyTo, otid string, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	result, err := client.SendVoiceBytes(ctx, threadID, filename, mimeType, data, waveformJSON, replyTo, otid)
	if err != nil {
		return "", err
	}
	return encode(result)
}

func (c *Client) SendVoicePathJSON(threadID, filePath, filename, mimeType, waveformJSON, replyTo, otid string, timeoutSeconds int32) (string, error) {
	return c.SendVoicePathForwardedJSON(threadID, filePath, filename, mimeType, waveformJSON, replyTo, otid, "", false, timeoutSeconds)
}

func (c *Client) SendVoicePathForwardedJSON(threadID, filePath, filename, mimeType, waveformJSON, replyTo, otid, forwardedFromThreadID string, forwardedFromOwn bool, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	var forward *igcore.ForwardInfo
	if src := strings.TrimSpace(forwardedFromThreadID); src != "" {
		forward = &igcore.ForwardInfo{
			SourceThreadID: src,
			FromOwnMessage: forwardedFromOwn,
		}
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	result, err := client.SendVoiceFileForwarded(ctx, threadID, filePath, filename, mimeType, waveformJSON, replyTo, otid, forward)
	if err != nil {
		return "", err
	}
	return encode(result)
}

func (c *Client) ReactJSON(threadID, messageID, emoji string, remove bool, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	result, err := client.SendReaction(ctx, threadID, messageID, emoji, remove)
	if err != nil {
		return "", err
	}
	return encode(result)
}

func (c *Client) PinMessageJSON(threadID, messageID string, replaceOldest bool, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	result, err := client.PinMessage(ctx, threadID, messageID, replaceOldest)
	if err != nil {
		return "", err
	}
	return encode(result)
}

func (c *Client) UnpinMessageJSON(threadID, messageID string, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	result, err := client.UnpinMessage(ctx, threadID, messageID)
	if err != nil {
		return "", err
	}
	return encode(result)
}

func (c *Client) AddMembersJSON(threadID, userIGIDsJSON string, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	var userIGIDs []string
	if err := json.Unmarshal([]byte(strings.TrimSpace(userIGIDsJSON)), &userIGIDs); err != nil {
		return "", fmt.Errorf("parse user IG IDs: %w", err)
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	result, err := client.AddMembers(ctx, threadID, userIGIDs)
	if err != nil {
		return "", err
	}
	return encode(result)
}

func (c *Client) RemoveMemberJSON(threadID, userIGID string, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	result, err := client.RemoveMember(ctx, threadID, userIGID)
	if err != nil {
		return "", err
	}
	return encode(result)
}

func (c *Client) LeaveGroupJSON(threadID string, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	result, err := client.LeaveGroup(ctx, threadID)
	if err != nil {
		return "", err
	}
	return encode(result)
}

func (c *Client) DeleteThreadJSON(threadID string, markAsSpam bool, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	result, err := client.DeleteThread(ctx, threadID, markAsSpam)
	if err != nil {
		return "", err
	}
	return encode(result)
}

func (c *Client) AcceptMessageRequestJSON(threadID string, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	result, err := client.AcceptMessageRequest(ctx, threadID)
	if err != nil {
		return "", err
	}
	return encode(result)
}

func (c *Client) CreateGroupJSON(recipientFBIDsJSON, title, otid string, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	var recipientFBIDs []string
	if err := json.Unmarshal([]byte(strings.TrimSpace(recipientFBIDsJSON)), &recipientFBIDs); err != nil {
		return "", fmt.Errorf("parse recipient FBIDs: %w", err)
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	result, err := client.CreateGroup(ctx, recipientFBIDs, title, otid)
	if err != nil {
		return "", err
	}
	return encode(result)
}

func (c *Client) EditGroupTitleJSON(threadID, title string, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	result, err := client.EditGroupTitle(ctx, threadID, title)
	if err != nil {
		return "", err
	}
	return encode(result)
}

func (c *Client) EditGroupAvatarJSON(threadID string, avatar []byte, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	result, err := client.EditGroupAvatar(ctx, threadID, avatar)
	if err != nil {
		return "", err
	}
	return encode(result)
}

func (c *Client) RemoveGroupAvatarJSON(threadID string, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	result, err := client.RemoveGroupAvatar(ctx, threadID)
	if err != nil {
		return "", err
	}
	return encode(result)
}

func (c *Client) AddAdminsJSON(threadID, userIGIDsJSON string, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	var userIGIDs []string
	if err := json.Unmarshal([]byte(strings.TrimSpace(userIGIDsJSON)), &userIGIDs); err != nil {
		return "", fmt.Errorf("parse user IG IDs: %w", err)
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	result, err := client.AddAdmins(ctx, threadID, userIGIDs)
	if err != nil {
		return "", err
	}
	return encode(result)
}

func (c *Client) RemoveAdminsJSON(threadID, userIGIDsJSON string, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	var userIGIDs []string
	if err := json.Unmarshal([]byte(strings.TrimSpace(userIGIDsJSON)), &userIGIDs); err != nil {
		return "", fmt.Errorf("parse user IG IDs: %w", err)
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	result, err := client.RemoveAdmins(ctx, threadID, userIGIDs)
	if err != nil {
		return "", err
	}
	return encode(result)
}

// MarkReadJSON marks a thread read up to messageID. When longThreadID and
// timestampMS are provided (both come from the normalized thread view), no
// extra thread query is needed; otherwise the core resolves them itself.
func (c *Client) MarkReadJSON(threadID, messageID, longThreadID string, timestampMS int64, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	var result *igcore.MarkReadResult
	if messageID != "" && longThreadID != "" && timestampMS > 0 {
		result, err = client.MarkThreadReadAt(ctx, threadID, longThreadID, messageID, timestampMS)
	} else {
		result, err = client.MarkThreadRead(ctx, threadID, messageID)
	}
	if err != nil {
		return "", err
	}
	return encode(result)
}

func (c *Client) DownloadMediaJSON(threadID, messageID string, part int32, destPath string, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	result, err := client.DownloadMediaPart(ctx, threadID, messageID, int(part), destPath)
	if err != nil {
		return "", err
	}
	return encode(result)
}

// DownloadSharedMediaJSON downloads a shared reel, post, or story by its
// Instagram media ID and share URL. It does not need the source thread or
// message, so it works for shares older than the newest thread page.
func (c *Client) DownloadSharedMediaJSON(mediaID, shortcode, targetURL, destPath string, timeoutSeconds int32) (string, error) {
	client, err := c.client()
	if err != nil {
		return "", err
	}
	ctx, cancel := timeoutContext(timeoutSeconds)
	defer cancel()

	result, err := client.DownloadSharedMedia(ctx, mediaID, shortcode, targetURL, destPath)
	if err != nil {
		return "", err
	}
	return encode(result)
}

func (c *Client) client() (*igcore.Client, error) {
	if c == nil || c.inner == nil {
		return nil, errors.New("client is not initialized")
	}
	return c.inner, nil
}

func encode(value any) (string, error) {
	data, err := json.Marshal(value)
	if err != nil {
		return "", err
	}
	return string(data), nil
}

func timeoutContext(seconds int32) (context.Context, context.CancelFunc) {
	if seconds <= 0 {
		seconds = 90
	}
	return context.WithTimeout(context.Background(), time.Duration(seconds)*time.Second)
}
