package igcore

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"strconv"
	"strings"

	"go.mau.fi/mautrix-meta/pkg/messagix/graphql"
	"go.mau.fi/mautrix-meta/pkg/messagix/types"
)

// Web GraphQL docs for Instagram Notes (inbox tray). mautrix-meta has no
// notes support, so these are registered into upstream's exported doc map
// below. Doc IDs are web-pinned and rotate; recapture from the web client
// and update here if a request starts failing. Delete this block once an
// upstream pin ships these docs itself.
//
// Captured 2026-12-10 from the instagram.com web client.
const (
	notesTrayOperation     = "IGDInboxTrayQuery"
	notesTrayDocID         = "29891721373758621"
	notesCreateOperation   = "usePolarisCreateInboxTrayItemSubmitMutation"
	notesCreateDocID       = "29178303421838503"
	notesDeleteOperation   = "usePolarisDeleteInboxTrayItemSubmitMutation"
	notesDeleteDocID       = "28419182984337833"
	notesReplyOperation    = "usePolarisInboxTrayItemReplySubmitMutation"
	notesReplyDocID        = "35074735242169926"
	notesAudienceFollowers = 0 // followers you follow back; only value observed
	notesStylePlainText    = 0 // only style observed
	notesTrayItemTypeNote  = "note"
)

var notesGraphQLDocs = map[string]graphql.GraphQLDoc{
	notesTrayOperation:   {DocID: notesTrayDocID, FriendlyName: notesTrayOperation},
	notesCreateOperation: {DocID: notesCreateDocID, FriendlyName: notesCreateOperation},
	notesDeleteOperation: {DocID: notesDeleteDocID, FriendlyName: notesDeleteOperation},
	notesReplyOperation:  {DocID: notesReplyDocID, FriendlyName: notesReplyOperation},
}

func init() {
	registerNotesDocs()
}

// registerNotesDocs adds the notes operations to upstream's doc registry
// without overwriting entries upstream already provides.
func registerNotesDocs() {
	for name, doc := range notesGraphQLDocs {
		if _, exists := graphql.GraphQLDocs[name]; !exists {
			graphql.GraphQLDocs[name] = doc
		}
	}
}

// TrayView is the normalized notes tray from IGDInboxTrayQuery.
type TrayView struct {
	ProtocolVersion string     `json:"protocol_version"`
	Items           []NoteView `json:"items"`
}

// NoteView is one inbox tray item. Non-note item types keep their type
// string and zero note fields; callers should skip items they do not render.
type NoteView struct {
	TrayItemID  string           `json:"tray_item_id"`
	Type        string           `json:"type"`
	Text        string           `json:"text,omitempty"`
	Audience    int              `json:"audience,omitempty"`
	NoteStyle   int              `json:"note_style,omitempty"`
	IsEmojiOnly bool             `json:"is_emoji_only,omitempty"`
	CreatedAtMS int64            `json:"created_at_ms,omitempty"`
	Author      *ParticipantView `json:"author,omitempty"`
	// Music is set on music notes (note_style 1). Text may be empty or a
	// caption alongside the song.
	Music *NoteMusicView `json:"music,omitempty"`
}

// NoteMusicView is the song attached to a music note. AudioURL and
// CoverArtworkURL are signed CDN URLs and expire like other media URLs.
type NoteMusicView struct {
	Title           string `json:"title"`
	Artist          string `json:"artist"`
	CoverArtworkURL string `json:"cover_artwork_url,omitempty"`
	AudioURL        string `json:"audio_url,omitempty"`
	AudioClusterID  string `json:"audio_cluster_id"`
	StartTimeMS     int64  `json:"start_time_ms"`
	IsExplicit      bool   `json:"is_explicit,omitempty"`
}

// DeleteNoteResult confirms a tray item deletion. The delete response
// fields beyond its root were not captured, so the result echoes the ID.
type DeleteNoteResult struct {
	ProtocolVersion string `json:"protocol_version"`
	TrayItemID      string `json:"tray_item_id"`
	Deleted         bool   `json:"deleted"`
}

// NoteReplyResult confirms a reply to a tray item. The reply mutation
// returns only a boolean root, so the result echoes the request IDs.
type NoteReplyResult struct {
	ProtocolVersion string `json:"protocol_version"`
	TrayItemID      string `json:"tray_item_id"`
	OtherUserIGID   string `json:"other_user_igid"`
	Sent            bool   `json:"sent"`
}

// GetNotesTray fetches the notes tray through IGDInboxTrayQuery.
func (c *Client) GetNotesTray(ctx context.Context) (*TrayView, error) {
	if c == nil || c.inner == nil {
		return nil, errors.New("client is not initialized")
	}
	if _, err := c.bootstrap(ctx); err != nil {
		return nil, err
	}

	data, err := makeWebGraphQLRequest[*trayData](ctx, c, notesTrayOperation, struct{}{})
	if err != nil {
		return nil, err
	}
	if data == nil || data.Response == nil {
		return nil, errors.New("Instagram returned an empty notes tray")
	}

	items := make([]NoteView, 0, len(data.Response.Items))
	for _, item := range data.Response.Items {
		items = append(items, normalizeTrayItem(item, c.ownIGIDValue()))
	}
	return &TrayView{ProtocolVersion: ProtocolVersion, Items: items}, nil
}

// CreateNote posts a plain-text note through
// usePolarisCreateInboxTrayItemSubmitMutation. Posting while a note is
// active replaces it server-side; there is no separate edit.
func (c *Client) CreateNote(ctx context.Context, text string) (*NoteView, error) {
	if c == nil || c.inner == nil {
		return nil, errors.New("client is not initialized")
	}
	text = strings.TrimSpace(text)
	if text == "" {
		return nil, errors.New("note text is required")
	}
	if _, err := c.bootstrap(ctx); err != nil {
		return nil, err
	}
	ownIGID := c.ownIGIDValue()
	if ownIGID == "" {
		return nil, errors.New("viewer IG ID is unavailable; bootstrap did not return one")
	}

	// shortcut: per-client counter starting at 1, matching the web
	// client's per-session sequence. Verified live: a fresh process
	// resending "1" for a replacement post was accepted.
	mutationID := strconv.FormatInt(c.noteMutationSeq.Add(1), 10)
	variables := createNoteVariables{Input: createNoteInput{
		ActorID:          ownIGID,
		ClientMutationID: mutationID,
		AdditionalParams: createNoteAdditionalParams{NoteCreateParams: noteCreateParams{
			NoteStyle: notesStylePlainText,
			Text:      text,
		}},
		Audience:          notesAudienceFollowers,
		InboxTrayItemType: notesTrayItemTypeNote,
	}}

	data, err := makeWebGraphQLRequest[*createNoteData](ctx, c, notesCreateOperation, variables)
	if err != nil {
		return nil, err
	}
	if data == nil || data.Created == nil || data.Created.Item == nil {
		return nil, errors.New("Instagram returned an empty create note response")
	}

	note := normalizeTrayItem(*data.Created.Item, ownIGID)
	return &note, nil
}

// DeleteNote clears a tray item through
// usePolarisDeleteInboxTrayItemSubmitMutation. trayItemID comes from
// TrayView.Items or a CreateNote result.
func (c *Client) DeleteNote(ctx context.Context, trayItemID string) (*DeleteNoteResult, error) {
	if c == nil || c.inner == nil {
		return nil, errors.New("client is not initialized")
	}
	trayItemID = strings.TrimSpace(trayItemID)
	if trayItemID == "" {
		return nil, errors.New("tray item ID is required")
	}
	if _, err := c.bootstrap(ctx); err != nil {
		return nil, err
	}

	variables := deleteNoteVariables{InboxTrayItemID: trayItemID}
	data, err := makeWebGraphQLRequest[*deleteNoteData](ctx, c, notesDeleteOperation, variables)
	if err != nil {
		return nil, err
	}
	// Server returns an explicit null root on success (verified live).
	if data == nil || !data.Deleted.present {
		return nil, errors.New("Instagram returned an empty delete note response")
	}

	return &DeleteNoteResult{
		ProtocolVersion: ProtocolVersion,
		TrayItemID:      trayItemID,
		Deleted:         true,
	}, nil
}

// ReplyToNote sends a reply to another account's note through
// usePolarisInboxTrayItemReplySubmitMutation. The delivered message
// carries the note as an attachment (INSTAGRAM_MESSAGING_NOTE_XMA) and
// creates the thread server-side when none exists yet.
func (c *Client) ReplyToNote(ctx context.Context, trayItemID, otherUserIGID, text string) (*NoteReplyResult, error) {
	if c == nil || c.inner == nil {
		return nil, errors.New("client is not initialized")
	}
	trayItemID = strings.TrimSpace(trayItemID)
	otherUserIGID = strings.TrimSpace(otherUserIGID)
	text = strings.TrimSpace(text)
	if trayItemID == "" {
		return nil, errors.New("tray item ID is required")
	}
	if otherUserIGID == "" {
		return nil, errors.New("other user IG ID is required")
	}
	if text == "" {
		return nil, errors.New("reply text is required")
	}
	if _, err := c.bootstrap(ctx); err != nil {
		return nil, err
	}
	ownIGID := c.ownIGIDValue()
	if ownIGID == "" {
		return nil, errors.New("viewer IG ID is unavailable; bootstrap did not return one")
	}

	mutationID := strconv.FormatInt(c.noteMutationSeq.Add(1), 10)
	variables := replyNoteVariables{Input: replyNoteInput{
		ActorID:          ownIGID,
		ClientMutationID: mutationID,
		NoteID:           trayItemID,
		OtherUserIGID:    otherUserIGID,
		Text:             text,
	}}

	data, err := makeWebGraphQLRequest[*replyNoteData](ctx, c, notesReplyOperation, variables)
	if err != nil {
		return nil, err
	}
	if data == nil || !data.XigNotesReply {
		return nil, errors.New("Instagram did not accept the note reply")
	}

	return &NoteReplyResult{
		ProtocolVersion: ProtocolVersion,
		TrayItemID:      trayItemID,
		OtherUserIGID:   otherUserIGID,
		Sent:            true,
	}, nil
}

func (c *Client) ownIGIDValue() string {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.ownIGID
}

// makeWebGraphQLRequest calls a web GraphQL operation registered in
// upstream's doc map (notes and transcription register their own docs). It
// mirrors upstream's private wrapper: reload the index and retry once on
// the please-reload-page error.
func makeWebGraphQLRequest[T any](ctx context.Context, c *Client, name string, variables any) (T, error) {
	var zero T
	if c.inner.GetHTTP() == nil {
		return zero, errors.New("client is not initialized")
	}

	c.rpcMu.Lock()
	defer c.rpcMu.Unlock()
	for attempt := 0; ; attempt++ {
		_, respData, err := c.inner.GetHTTP().MakeGraphQLRequest(ctx, name, variables)
		if err != nil {
			return zero, err
		}
		var wrapped graphql.Response[T]
		if err := json.Unmarshal(respData, &wrapped); err != nil {
			return zero, fmt.Errorf("failed to unmarshal %s response: %w", name, err)
		}
		if wrapped.ErrorCode == types.ErrPleaseReloadPage.ErrorCode && attempt == 0 {
			didReload, reloadErr := c.inner.ReloadIndex(ctx)
			if reloadErr != nil {
				return zero, wrapped.AsError()
			}
			if didReload {
				continue
			}
		}
		if err := wrapped.AsError(); err != nil {
			return zero, err
		}
		return wrapped.Data, nil
	}
}

type trayData struct {
	Response *trayResponseWire `json:"response"`
}

type trayResponseWire struct {
	Items []trayItemWire `json:"inbox_tray_items"`
}

type createNoteData struct {
	Created *struct {
		Item *trayItemWire `json:"inbox_tray_item"`
	} `json:"xdt_create_inbox_tray_item"`
}

type deleteNoteData struct {
	Deleted presentRaw `json:"xdt_delete_inbox_tray_item"`
}

type replyNoteData struct {
	XigNotesReply bool `json:"xig_notes_reply"`
}

// presentRaw records whether its key appeared, including as explicit null
// (the delete mutation's success response).
type presentRaw struct{ present bool }

func (p *presentRaw) UnmarshalJSON([]byte) error {
	p.present = true
	return nil
}

type trayItemWire struct {
	ID       string        `json:"inbox_tray_item_id"`
	Type     string        `json:"inbox_tray_item_type"`
	NoteDict *noteDictWire `json:"note_dict"`
	PogInfo  *pogInfoWire  `json:"pog_info"`
}

type noteDictWire struct {
	Audience         int                   `json:"audience"`
	AuthorID         string                `json:"author_id"`
	CreatedAt        flexInt64             `json:"created_at"`
	IsEmojiOnly      bool                  `json:"is_emoji_only"`
	NoteStyle        int                   `json:"note_style"`
	Text             string                `json:"text"`
	NoteResponseInfo *noteResponseInfoWire `json:"note_response_info"`
}

type noteResponseInfoWire struct {
	Music *musicNoteInfoWire `json:"music_note_response_info"`
}

type musicNoteInfoWire struct {
	MusicInfo *struct {
		Asset       *musicAssetInfoWire       `json:"music_asset_info"`
		Consumption *musicConsumptionInfoWire `json:"music_consumption_info"`
	} `json:"music_info"`
}

type musicAssetInfoWire struct {
	AudioClusterID           string `json:"audio_cluster_id"`
	CoverArtworkURI          string `json:"cover_artwork_uri"`
	DisplayArtist            string `json:"display_artist"`
	IsExplicit               bool   `json:"is_explicit"`
	ProgressiveDownloadURL   string `json:"progressive_download_url"`
	Title                    string `json:"title"`
	Web30sPreviewDownloadURL string `json:"web_30s_preview_download_url"`
}

type musicConsumptionInfoWire struct {
	AudioAssetStartTimeInMS flexInt64 `json:"audio_asset_start_time_in_ms"`
	ShouldMuteAudio         bool      `json:"should_mute_audio"`
}

type pogInfoWire struct {
	PogUsers []pogUserWire `json:"pog_users"`
}

type pogUserWire struct {
	ID                   string    `json:"id"`
	Username             string    `json:"username"`
	FullName             string    `json:"full_name"`
	InteropMessagingFBID flexInt64 `json:"interop_messaging_user_fbid"`
	ProfilePicURL        string    `json:"profile_pic_url"`
	ProfilePicURLHD      string    `json:"profile_pic_url_hd"`
}

type createNoteVariables struct {
	Input createNoteInput `json:"input"`
}

type createNoteInput struct {
	ActorID           string                     `json:"actor_id"`
	ClientMutationID  string                     `json:"client_mutation_id"`
	AdditionalParams  createNoteAdditionalParams `json:"additional_params"`
	Audience          int                        `json:"audience"`
	InboxTrayItemType string                     `json:"inbox_tray_item_type"`
}

type createNoteAdditionalParams struct {
	NoteCreateParams noteCreateParams `json:"note_create_params"`
}

type noteCreateParams struct {
	// No omitempty: the web client sends an explicit null.
	NoteCreateInfo *string `json:"note_create_info"`
	NoteStyle      int     `json:"note_style"`
	Text           string  `json:"text"`
}

type deleteNoteVariables struct {
	InboxTrayItemID string `json:"inbox_tray_item_id"`
}

type replyNoteVariables struct {
	Input replyNoteInput `json:"input"`
}

type replyNoteInput struct {
	ActorID          string `json:"actor_id"`
	ClientMutationID string `json:"client_mutation_id"`
	NoteID           string `json:"note_id"`
	OtherUserIGID    string `json:"other_user_igid"`
	Text             string `json:"text"`
}

func normalizeTrayItem(item trayItemWire, ownIGID string) NoteView {
	view := NoteView{
		TrayItemID: strings.TrimSpace(item.ID),
		Type:       strings.TrimSpace(item.Type),
	}
	if item.NoteDict != nil {
		view.Text = item.NoteDict.Text
		view.Audience = item.NoteDict.Audience
		view.NoteStyle = item.NoteDict.NoteStyle
		view.IsEmojiOnly = item.NoteDict.IsEmojiOnly
		view.CreatedAtMS = int64(item.NoteDict.CreatedAt) * 1000
		view.Music = normalizeNoteMusic(item.NoteDict.NoteResponseInfo)
	}
	if item.PogInfo != nil && len(item.PogInfo.PogUsers) > 0 {
		user := item.PogInfo.PogUsers[0]
		avatarURL := strings.TrimSpace(user.ProfilePicURLHD)
		if avatarURL == "" {
			avatarURL = strings.TrimSpace(user.ProfilePicURL)
		}
		authorIGID := strings.TrimSpace(user.ID)
		authorID := ""
		if item.NoteDict != nil {
			authorID = strings.TrimSpace(item.NoteDict.AuthorID)
		}
		view.Author = &ParticipantView{
			IGID:      authorIGID,
			FBID:      int64(user.InteropMessagingFBID),
			Username:  strings.TrimSpace(user.Username),
			Name:      strings.TrimSpace(user.FullName),
			AvatarURL: avatarURL,
			IsViewer:  ownIGID != "" && (authorIGID == ownIGID || authorID == ownIGID),
		}
	}
	return view
}

func normalizeNoteMusic(info *noteResponseInfoWire) *NoteMusicView {
	if info == nil || info.Music == nil || info.Music.MusicInfo == nil || info.Music.MusicInfo.Asset == nil {
		return nil
	}
	asset := info.Music.MusicInfo.Asset
	music := &NoteMusicView{
		Title:           strings.TrimSpace(asset.Title),
		Artist:          strings.TrimSpace(asset.DisplayArtist),
		CoverArtworkURL: strings.TrimSpace(asset.CoverArtworkURI),
		AudioURL:        strings.TrimSpace(asset.ProgressiveDownloadURL),
		AudioClusterID:  strings.TrimSpace(asset.AudioClusterID),
		IsExplicit:      asset.IsExplicit,
	}
	if music.AudioURL == "" {
		music.AudioURL = strings.TrimSpace(asset.Web30sPreviewDownloadURL)
	}
	if consumption := info.Music.MusicInfo.Consumption; consumption != nil {
		music.StartTimeMS = int64(consumption.AudioAssetStartTimeInMS)
	}
	return music
}

// flexInt64 accepts both JSON numbers and numeric strings.
type flexInt64 int64

func (f *flexInt64) UnmarshalJSON(data []byte) error {
	s := strings.TrimSpace(string(data))
	if s == "null" || s == "" {
		*f = 0
		return nil
	}
	if unquoted, err := strconv.Unquote(s); err == nil {
		s = unquoted
	}
	if parsed, err := strconv.ParseInt(s, 10, 64); err == nil {
		*f = flexInt64(parsed)
		return nil
	}
	parsed, err := strconv.ParseFloat(s, 64)
	if err != nil {
		return fmt.Errorf("invalid integer %q: %w", s, err)
	}
	*f = flexInt64(int64(parsed))
	return nil
}
