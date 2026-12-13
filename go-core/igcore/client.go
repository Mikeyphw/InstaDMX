package igcore

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"os"
	"sort"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"
	"unicode/utf16"

	"github.com/rs/zerolog"
	"go.mau.fi/mautrix-meta/pkg/instameow"
	"go.mau.fi/mautrix-meta/pkg/instameow/slidetypes"
	"go.mau.fi/mautrix-meta/pkg/messagix/cookies"
	"go.mau.fi/mautrix-meta/pkg/messagix/httpclient"
	"go.mau.fi/mautrix-meta/pkg/messagix/methods"
	"go.mau.fi/mautrix-meta/pkg/messagix/types"
)

type Options struct {
	LogLevel  zerolog.Level
	LogOutput io.Writer
	OnEvent   func(Event)
}

type Client struct {
	inner   *instameow.Client
	log     zerolog.Logger
	onEvent func(Event)

	mu sync.Mutex
	// rpcMu serializes calls into instameow's HTTPClient, whose request counter
	// and refreshed configs are not concurrency-safe. CDN media downloads bypass
	// instameow and run without holding rpcMu.
	rpcMu             sync.Mutex
	noteMutationSeq   atomic.Int64
	bootstrapped      bool
	ownFBID           int64
	ownIGID           string
	reconnectionState json.RawMessage
	seqID             int64
	seqIDTS           time.Time
	loadedFromCache   bool

	flap     *flapDetector
	cache    *threadCache
	presence *presenceState
}

// New creates a read-only protocol client. LoadMailbox performs the inbox page
// bootstrap and the mailbox GraphQL query; it does not open the DGW socket.
func New(cs *cookies.Cookies, options Options) (*Client, error) {
	if cs == nil {
		return nil, errors.New("cookies are required")
	}

	output := options.LogOutput
	if output == nil {
		output = os.Stderr
	}
	logger := zerolog.New(zerolog.ConsoleWriter{
		Out:        output,
		TimeFormat: time.RFC3339,
		NoColor:    true,
	}).Level(options.LogLevel).With().Timestamp().Logger()

	inner := instameow.NewClient(instameow.ClientParams{
		Cookies: cs,
		Log:     logger,
	})

	client := &Client{
		inner:   inner,
		log:     logger,
		onEvent: options.OnEvent,
		flap:    newFlapDetector(watchFlapWindow, watchFlapThreshold),
		cache:   newThreadCache(),
	}
	inner.SetEventHandler(func(_ context.Context, event slidetypes.ClientEvent) error {
		return client.handleEvent(event)
	})

	return client, nil
}

// ExportCookiesJSON returns the current cookie jar as flat JSON so the app can
// persist values Instagram rotated during a request. The output is accepted by
// ParseCookies. An incomplete session is refused so a failed request cannot
// overwrite a valid stored session.
func (c *Client) ExportCookiesJSON() (string, error) {
	if c == nil || c.inner == nil {
		return "", errors.New("client is not initialized")
	}
	cs := c.inner.GetCookies()
	if cs == nil {
		return "", errors.New("client has no cookies")
	}
	if missing := cs.GetMissingCookieNames(); len(missing) > 0 {
		return "", fmt.Errorf("session cookies incomplete: %s", joinCookieNames(missing))
	}

	values := make(map[string]string)
	for name, value := range cs.GetAll() {
		values[string(name)] = value
	}
	data, err := json.Marshal(values)
	if err != nil {
		return "", fmt.Errorf("marshal cookies: %w", err)
	}
	return string(data), nil
}

// LoadMailbox fetches the newest inbox page. A positive limit caps it to that
// many threads; zero keeps whatever the server returns.
func (c *Client) LoadMailbox(ctx context.Context, limit int) (*MailboxView, error) {
	if c == nil || c.inner == nil {
		return nil, errors.New("client is not initialized")
	}

	c.rpcMu.Lock()
	viewer, mailbox, err := c.inner.LoadIndex(ctx)
	var ownFBID int64
	var gotSeqID bool
	if err == nil && validViewer(viewer) && mailbox != nil {
		ownFBID = c.recordViewer(viewer)
		if mailbox.UQSeqID > 0 {
			c.recordSeqID(mailbox.UQSeqID, time.Now())
			gotSeqID = true
		}
	}
	c.rpcMu.Unlock()
	if err != nil {
		return nil, err
	}
	if !validViewer(viewer) {
		return nil, errors.New("Instagram did not return a valid viewer; the session may be expired")
	}
	if mailbox == nil {
		return nil, errors.New("Instagram returned an empty mailbox")
	}
	if gotSeqID {
		c.emitSyncStateEvent()
	}

	return newMailboxView(viewer, mailbox, ownFBID, limit), nil
}

const (
	FolderInbox   = "INBOX"
	FolderPending = "PENDING"
	FolderSpam    = "SPAM"
)

func normalizeFolder(folder string) (string, error) {
	switch strings.ToUpper(strings.TrimSpace(folder)) {
	case FolderInbox:
		return FolderInbox, nil
	case FolderPending:
		return FolderPending, nil
	case FolderSpam:
		return FolderSpam, nil
	default:
		return "", fmt.Errorf("unsupported folder %q (want INBOX, PENDING, or SPAM)", folder)
	}
}

// LoadMailboxPage fetches the older inbox page after cursor using
// IGDThreadListOffMsysPaginationQuery. The cursor is the end_cursor of a
// previous mailbox page.
func (c *Client) LoadMailboxPage(ctx context.Context, cursor string, limit int) (*MailboxPageView, error) {
	if c == nil || c.inner == nil {
		return nil, errors.New("client is not initialized")
	}
	cursor = strings.TrimSpace(cursor)
	if cursor == "" {
		return nil, errors.New("cursor is required")
	}
	return c.LoadFolderPage(ctx, FolderInbox, cursor, limit)
}

// LoadFolderPage fetches a page from INBOX, PENDING, or SPAM using
// IGDThreadListOffMsysPaginationQuery. Pass an empty cursor for the first page.
func (c *Client) LoadFolderPage(ctx context.Context, folder, cursor string, limit int) (*MailboxPageView, error) {
	if c == nil || c.inner == nil {
		return nil, errors.New("client is not initialized")
	}

	normalized, err := normalizeFolder(folder)
	if err != nil {
		return nil, err
	}
	cursor = strings.TrimSpace(cursor)
	if limit <= 0 {
		limit = 20
	}
	if limit > 50 {
		limit = 50
	}

	ownFBID, err := c.bootstrap(ctx)
	if err != nil {
		return nil, err
	}

	request := slidetypes.MakePaginateMailboxRequest(ownFBID, cursor, normalized, nil)
	request.Count = limit
	c.rpcMu.Lock()
	response, err := c.inner.PaginateMailbox(ctx, request)
	c.rpcMu.Unlock()
	if err != nil {
		return nil, err
	}
	if response == nil || response.Mailbox == nil {
		return nil, errors.New("Instagram returned an empty folder page")
	}

	return newMailboxPageViewForFolder(response.Mailbox, ownFBID, normalized), nil
}

// LoadThread fetches the newest page of a thread and normalizes it. threadID is
// the short IG chat ID from MailboxView.Threads[].ID, which instameow sends as
// the thread_fbid GraphQL variable.
func (c *Client) LoadThread(ctx context.Context, threadID string, limit int) (*ThreadDetailView, error) {
	if c == nil || c.inner == nil {
		return nil, errors.New("client is not initialized")
	}

	threadID = strings.TrimSpace(threadID)
	if threadID == "" {
		return nil, errors.New("thread ID is required")
	}
	if limit <= 0 {
		limit = 20
	}
	if limit > 100 {
		limit = 100
	}

	ownFBID, err := c.bootstrap(ctx)
	if err != nil {
		return nil, err
	}

	request := slidetypes.MakeGetThreadInfoRequest(threadID)
	request.InitialMessagePageCount = limit

	c.rpcMu.Lock()
	response, err := c.inner.GetThread(ctx, request)
	c.rpcMu.Unlock()
	if err != nil {
		return nil, err
	}
	if response == nil || response.ThreadInfo.AsIGDirectThread == nil {
		return nil, errors.New("Instagram returned an empty thread")
	}

	thread := response.ThreadInfo.AsIGDirectThread
	if ownFBID == 0 && thread.Viewer != nil {
		ownFBID = thread.Viewer.InteropMessagingUserFBID
	}
	c.mu.Lock()
	ownIGID := c.ownIGID
	c.mu.Unlock()

	detail := newThreadDetailViewWithViewer(thread, ownFBID, ownIGID, limit)
	c.cacheLoadedThread(threadID, detail)
	return detail, nil
}

// LoadOlderMessages fetches the page after afterCursor using
// IGDMessageListOffMsysQuery. The cursor is the oldest_cursor returned by a
// previous thread page.
func (c *Client) LoadOlderMessages(ctx context.Context, threadID, afterCursor string, limit int) (*ThreadPageView, error) {
	if c == nil || c.inner == nil {
		return nil, errors.New("client is not initialized")
	}

	threadID = strings.TrimSpace(threadID)
	afterCursor = strings.TrimSpace(afterCursor)
	if threadID == "" {
		return nil, errors.New("thread ID is required")
	}
	if afterCursor == "" {
		return nil, errors.New("after cursor is required")
	}
	if limit <= 0 {
		limit = 20
	}
	if limit > 100 {
		limit = 100
	}

	ownFBID, err := c.bootstrap(ctx)
	if err != nil {
		return nil, err
	}

	c.rpcMu.Lock()
	response, err := c.inner.PaginateMessages(ctx, buildPaginateMessagesRequest(threadID, afterCursor, limit))
	c.rpcMu.Unlock()
	if err != nil {
		return nil, err
	}
	if response == nil || response.ThreadInfo.AsIGDirectThread == nil {
		return nil, errors.New("Instagram returned an empty message page")
	}

	page := response.ThreadInfo.AsIGDirectThread
	messages, hasMoreOlder, oldestCursor := normalizeMessagePage(page.Messages, ownFBID, nil, limit)
	view := &ThreadPageView{
		ProtocolVersion: ProtocolVersion,
		ThreadID:        threadID,
		Messages:        messages,
		HasMoreOlder:    hasMoreOlder,
		OldestCursor:    oldestCursor,
	}
	c.cacheOlderMessages(threadID, view)
	return view, nil
}

func buildPaginateMessagesRequest(threadID, afterCursor string, limit int) *slidetypes.PaginateMessagesRequest {
	after := afterCursor
	return &slidetypes.PaginateMessagesRequest{
		AfterCursor:             &after,
		FirstN:                  limit,
		ThreadID:                threadID,
		InitialMessagePageCount: limit,
	}
}

// bootstrap validates the cookies and parses the inbox page once per client.
// LoadMailbox does this implicitly; LoadThread calls it so a standalone thread
// command does not rely on empty bootstrap configs.
func (c *Client) bootstrap(ctx context.Context) (int64, error) {
	c.mu.Lock()
	if c.bootstrapped {
		ownFBID := c.ownFBID
		c.mu.Unlock()
		return ownFBID, nil
	}
	c.mu.Unlock()

	c.rpcMu.Lock()

	c.mu.Lock()
	if c.bootstrapped {
		ownFBID := c.ownFBID
		c.mu.Unlock()
		c.rpcMu.Unlock()
		return ownFBID, nil
	}
	c.mu.Unlock()

	viewer, mailbox, err := c.inner.LoadIndex(ctx)
	if err != nil {
		c.rpcMu.Unlock()
		return 0, err
	}
	if !validViewer(viewer) {
		c.rpcMu.Unlock()
		return 0, errors.New("Instagram did not return a valid viewer; the session may be expired")
	}

	ownFBID := c.resolveOwnFBID(viewer)
	var gotSeqID bool
	c.mu.Lock()
	c.ownFBID = ownFBID
	c.ownIGID = strings.TrimSpace(viewer.ID)
	c.bootstrapped = true
	c.loadedFromCache = false
	if mailbox != nil && mailbox.UQSeqID > 0 {
		c.seqID = mailbox.UQSeqID
		c.seqIDTS = time.Now()
		gotSeqID = true
	}
	c.mu.Unlock()
	c.rpcMu.Unlock()

	if gotSeqID {
		c.emitSyncStateEvent()
	}
	return ownFBID, nil
}

func (c *Client) recordViewer(viewer *types.PolarisViewer) int64 {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.ownFBID = c.resolveOwnFBID(viewer)
	if viewer != nil {
		c.ownIGID = strings.TrimSpace(viewer.ID)
	}
	c.bootstrapped = true
	return c.ownFBID
}

// resolveOwnFBID prefers the internal EIMU ID used by message senders and
// participants. PolarisViewer.Data.Fbid is the profile ID and can be a
// different value.
func (c *Client) resolveOwnFBID(viewer *types.PolarisViewer) int64 {
	if ownFBID := c.inner.GetOwnFBID(); ownFBID != 0 {
		return ownFBID
	}
	if viewer != nil {
		return viewer.GetFBID()
	}
	return 0
}

func validViewer(viewer *types.PolarisViewer) bool {
	return viewer != nil && viewer.ID != "" && viewer.Data.Fbid != ""
}

// Bootstrap validates the cookies and parses the inbox page without opening
// the DGW socket. It is a no-op after the first successful call.
func (c *Client) Bootstrap(ctx context.Context) error {
	if c == nil || c.inner == nil {
		return errors.New("client is not initialized")
	}
	_, err := c.bootstrap(ctx)
	return err
}

const (
	initialWatchBackoff   = 1 * time.Second
	maxWatchBackoff       = 30 * time.Second
	stableWatchConnection = 30 * time.Second
)

// Watch connects to DGW and blocks until ctx is canceled. It reconnects after
// clean socket closes and re-bootstraps if Instagram requests a resnapshot.
// Transient bootstrap failures are retried with exponential backoff; permanent
// session failures are returned instead of retried forever.
//
// Instagram sometimes accepts the stream and then closes it immediately. The
// underlying client reconnects such streams without delay, so Watch installs a
// flap detector that cancels the inner connect after repeated short-lived
// sessions and applies a much longer cool-down.
func (c *Client) Watch(ctx context.Context) error {
	if c == nil || c.inner == nil {
		return errors.New("client is not initialized")
	}

	backoff := initialWatchBackoff
	flapBackoff := watchFlapBackoff
	for {
		if err := c.bootstrapForWatch(ctx); err != nil {
			if ctx.Err() != nil {
				return nil
			}
			if !shouldRetryWatch(err) {
				return err
			}
			if err := sleepContext(ctx, backoff); err != nil {
				return nil
			}
			backoff = nextWatchBackoff(backoff)
			continue
		}

		started := time.Now()
		connectCtx, cancelConnect := context.WithCancel(ctx)
		if c.flap != nil {
			c.flap.begin(cancelConnect)
		}
		// Presence rides its own socket (presence.go) beside instameow's;
		// it shares this context so a dropped session stops both.
		go c.runPresence(connectCtx)
		c.inner.Connect(connectCtx)
		cancelConnect()
		tripped := c.flap != nil && c.flap.finish()
		if ctx.Err() != nil {
			return nil
		}

		// The stream subscribed and then dropped repeatedly. Wait longer than
		// the normal transient-failure backoff before trying again.
		if tripped {
			c.markUnbootstrapped()
			if err := sleepContext(ctx, flapBackoff); err != nil {
				return nil
			}
			flapBackoff = nextFlapBackoff(flapBackoff)
			backoff = initialWatchBackoff
			continue
		}

		if time.Since(started) >= stableWatchConnection {
			backoff = initialWatchBackoff
			flapBackoff = watchFlapBackoff
		}

		// Connect returns on a clean close or after a resnapshot request.
		// Refresh the bootstrap and sequence cursor before reconnecting.
		c.markUnbootstrapped()
		if err := sleepContext(ctx, backoff); err != nil {
			return nil
		}
		backoff = nextWatchBackoff(backoff)
	}
}

func nextWatchBackoff(current time.Duration) time.Duration {
	if current <= 0 {
		return initialWatchBackoff
	}
	next := current * 2
	if next > maxWatchBackoff {
		return maxWatchBackoff
	}
	return next
}

func shouldRetryWatch(err error) bool {
	if err == nil {
		return false
	}
	if errors.Is(err, context.Canceled) || errors.Is(err, context.DeadlineExceeded) {
		return false
	}
	return !httpclient.IsPermanentRequestError(err)
}

func sleepContext(ctx context.Context, duration time.Duration) error {
	timer := time.NewTimer(duration)
	defer timer.Stop()
	select {
	case <-ctx.Done():
		return ctx.Err()
	case <-timer.C:
		return nil
	}
}

func (c *Client) markUnbootstrapped() {
	c.mu.Lock()
	c.bootstrapped = false
	c.mu.Unlock()
}

const MaxTextLength = 1000

// NewOTID returns a new epoch-based offline threading ID.
func NewOTID() string {
	return strconv.FormatInt(methods.GenerateEpochID(), 10)
}

type SendResult struct {
	ProtocolVersion    string        `json:"protocol_version"`
	ThreadID           string        `json:"thread_id"`
	OfflineThreadingID string        `json:"offline_threading_id"`
	MessageID          string        `json:"message_id,omitempty"`
	ID                 string        `json:"id,omitempty"`
	TimestampMS        int64         `json:"timestamp_ms,omitempty"`
	Text               string        `json:"text"`
	Mentions           []MentionView `json:"mentions,omitempty"`
	IsForwarded        bool          `json:"is_forwarded,omitempty"`
}

// ForwardInfo marks an outgoing text or media send as forwarded from another
// message. SourceThreadID must be Instagram's long thread ID (ThreadView.ThreadID).
type ForwardInfo struct {
	SourceThreadID string
	FromOwnMessage bool
}

// MentionInput describes one mention span to attach to an outgoing text message.
// Offset and Length are in UTF-16 code units. For MentionTypeEveryone, FBID
// should be the thread_key; if 0, a numeric threadID is used as fallback.
type MentionInput struct {
	Offset int    `json:"offset"`
	Length int    `json:"length"`
	Type   string `json:"type"`
	FBID   int64  `json:"fbid,omitempty"`
}

// SendText sends a plain text message to an existing thread. threadID is the
// short IG chat ID (ThreadInfo.ID). otid may be empty, in which case a new
// epoch/OTID is generated; pass the same value when retrying a send.
func (c *Client) SendText(ctx context.Context, threadID, text, replyTo, otid string) (*SendResult, error) {
	return c.SendTextForwarded(ctx, threadID, text, replyTo, otid, nil, nil)
}

// SendTextWithMentions sends a text message with optional person or @everyone mentions.
func (c *Client) SendTextWithMentions(ctx context.Context, threadID, text, replyTo, otid string, mentions []MentionInput) (*SendResult, error) {
	return c.SendTextForwarded(ctx, threadID, text, replyTo, otid, mentions, nil)
}

// SendTextForwarded sends a text message with optional mentions and forward metadata.
func (c *Client) SendTextForwarded(ctx context.Context, threadID, text, replyTo, otid string, mentions []MentionInput, forward *ForwardInfo) (*SendResult, error) {
	if c == nil || c.inner == nil {
		return nil, errors.New("client is not initialized")
	}

	request, err := buildSendTextRequestWithForward(threadID, text, replyTo, otid, mentions, forward)
	if err != nil {
		return nil, err
	}
	if _, err := c.bootstrap(ctx); err != nil {
		return nil, err
	}

	c.rpcMu.Lock()
	response, err := c.inner.SendMessage(ctx, request)
	c.rpcMu.Unlock()
	if err != nil {
		return nil, err
	}
	if response == nil {
		return nil, errors.New("Instagram returned an empty send response")
	}

	return newSendResult(strings.TrimSpace(threadID), request, response.Message), nil
}

func buildSendTextRequest(threadID, text, replyTo, otid string) (*slidetypes.SendTextRequest, error) {
	return buildSendTextRequestWithForward(threadID, text, replyTo, otid, nil, nil)
}

func buildSendTextRequestWithMentions(threadID, text, replyTo, otid string, mentions []MentionInput) (*slidetypes.SendTextRequest, error) {
	return buildSendTextRequestWithForward(threadID, text, replyTo, otid, mentions, nil)
}

func buildSendTextRequestWithForward(threadID, text, replyTo, otid string, mentions []MentionInput, forward *ForwardInfo) (*slidetypes.SendTextRequest, error) {
	threadID = strings.TrimSpace(threadID)
	if threadID == "" {
		return nil, errors.New("thread ID is required")
	}
	if strings.TrimSpace(text) == "" {
		return nil, errors.New("text is required")
	}
	if length := len([]rune(text)); length > MaxTextLength {
		return nil, fmt.Errorf("text is %d characters; the maximum is %d", length, MaxTextLength)
	}
	if otid == "" {
		otid = strconv.FormatInt(methods.GenerateEpochID(), 10)
	}
	request := newSendTextRequest(threadID, text, otid)
	if replyTo != "" {
		request.ReplyToMessageID = &replyTo
	}
	if forward != nil {
		sourceID := strings.TrimSpace(forward.SourceThreadID)
		if sourceID == "" {
			return nil, errors.New("forwarded source thread ID is required")
		}
		fromOwn := forward.FromOwnMessage
		request.ForwardedFromThreadID = &sourceID
		request.IsForwardedFromOwnMessage = &fromOwn
	}
	if len(mentions) > 0 {
		utf16Units := utf16.Encode([]rune(text))
		origUTF16Len := len(utf16Units)
		sorted := make([]MentionInput, len(mentions))
		copy(sorted, mentions)
		sort.SliceStable(sorted, func(i, j int) bool {
			return sorted[i].Offset < sorted[j].Offset
		})
		seenUsers := make(map[int64]bool, len(sorted))
		shift := 0
		for _, m := range sorted {
			if m.Offset < 0 || m.Length <= 0 || m.Offset+m.Length > origUTF16Len {
				return nil, fmt.Errorf("mention span [%d, %d) is out of range for text length %d", m.Offset, m.Offset+m.Length, origUTF16Len)
			}
			offset := m.Offset + shift
			length := m.Length
			kind := strings.ToLower(strings.TrimSpace(m.Type))
			if kind == "" {
				kind = MentionTypePerson
			}
			switch kind {
			case MentionTypePerson:
				if m.FBID <= 0 {
					return nil, errors.New("person mention requires a positive fbid")
				}
				request.Mentions = append(request.Mentions, slidetypes.InputMention{
					Offset: offset,
					Length: length,
					FBID:   m.FBID,
				})
				if !seenUsers[m.FBID] {
					seenUsers[m.FBID] = true
					request.MentionedUserIDs = append(request.MentionedUserIDs, strconv.FormatInt(m.FBID, 10))
				}
			case MentionTypeEveryone:
				targetID := m.FBID
				if targetID <= 0 {
					parsed, err := strconv.ParseInt(threadID, 10, 64)
					if err != nil || parsed <= 0 {
						return nil, errors.New("everyone mention requires a positive thread fbid")
					}
					targetID = parsed
				}
				// Instagram's official client inserts U+200D (ZWJ) after '@' in
				// "@everyone" so its mobile @username linkifier does not turn
				// the command into a clickable link to the @everyone account.
				const zwj uint16 = 0x200D
				if offset < len(utf16Units) && utf16Units[offset] == '@' &&
					(length < 2 || offset+1 >= len(utf16Units) || utf16Units[offset+1] != zwj) {
					updated := make([]uint16, len(utf16Units)+1)
					copy(updated, utf16Units[:offset+1])
					updated[offset+1] = zwj
					copy(updated[offset+2:], utf16Units[offset+1:])
					utf16Units = updated
					length++
					shift++
				}
				request.Commands = append(request.Commands, slidetypes.InputCommand{
					Offset:           offset,
					Length:           length,
					Type:             "EVERYONE",
					UserOrThreadFBID: targetID,
				})
			default:
				return nil, fmt.Errorf("unsupported mention type %q", m.Type)
			}
		}
		if shift > 0 {
			request.Text.Value = string(utf16.Decode(utf16Units))
		}
	}
	return request, nil
}

func newSendTextRequest(threadID, text, otid string) *slidetypes.SendTextRequest {
	threadIDCopy := threadID
	attribution := "igd_web_chat_tab:in_thread"
	return &slidetypes.SendTextRequest{
		IGThreadIGID:       &threadIDCopy,
		OfflineThreadingID: otid,
		RecipientIGIDs:     []string{},
		Text:               slidetypes.SensitiveString{Value: text},
		Mentions:           []slidetypes.InputMention{},
		MentionedUserIDs:   []string{},
		Commands:           []slidetypes.InputCommand{},
		SendAttribution:    &attribution,
	}
}

func newSendResult(threadID string, request *slidetypes.SendTextRequest, message slidetypes.SentMessage) *SendResult {
	var timestampMS int64
	if !message.TimestampMS.IsZero() {
		timestampMS = message.TimestampMS.UnixMilli()
	}
	var mentions []MentionView
	if request != nil && (len(request.Mentions) > 0 || len(request.Commands) > 0) {
		mentions = make([]MentionView, 0, len(request.Mentions)+len(request.Commands))
		for _, m := range request.Mentions {
			mentions = append(mentions, MentionView{
				Offset: m.Offset,
				Length: m.Length,
				Type:   MentionTypePerson,
				FBID:   m.FBID,
			})
		}
		for _, cmd := range request.Commands {
			if cmd.Type == "EVERYONE" {
				mentions = append(mentions, MentionView{
					Offset: cmd.Offset,
					Length: cmd.Length,
					Type:   MentionTypeEveryone,
					FBID:   cmd.UserOrThreadFBID,
				})
			}
		}
		sort.SliceStable(mentions, func(i, j int) bool {
			return mentions[i].Offset < mentions[j].Offset
		})
	}
	return &SendResult{
		ProtocolVersion:    ProtocolVersion,
		ThreadID:           threadID,
		OfflineThreadingID: request.OfflineThreadingID,
		MessageID:          message.MessageID,
		ID:                 message.ID,
		TimestampMS:        timestampMS,
		Text:               request.Text.Value,
		Mentions:           mentions,
		IsForwarded:        request != nil && request.ForwardedFromThreadID != nil && *request.ForwardedFromThreadID != "",
	}
}

// Close is a no-op today. The read-only paths do not hold a socket or
// background goroutine; Watch does, and exits when its context is canceled.
func (c *Client) Close() {}
