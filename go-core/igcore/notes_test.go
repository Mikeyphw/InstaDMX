package igcore

import (
	"context"
	"encoding/json"
	"io"
	"net/http"
	"net/url"
	"strings"
	"testing"

	"go.mau.fi/mautrix-meta/pkg/instameow/slidetypes"
	"go.mau.fi/mautrix-meta/pkg/messagix/graphql"
)

const notesTestOwnIGID = "17841400000000099"

type notesRoundTrip func(*http.Request) (*http.Response, error)

func (fn notesRoundTrip) RoundTrip(request *http.Request) (*http.Response, error) {
	return fn(request)
}

func newNotesTestClient(t *testing.T) *Client {
	t.Helper()
	client := newProfileTestClient(t)
	client.ownIGID = notesTestOwnIGID
	return client
}

func notesJSONResponse(body string) *http.Response {
	return &http.Response{
		StatusCode: http.StatusOK,
		Header:     http.Header{"Content-Type": []string{"application/json"}},
		Body:       io.NopCloser(strings.NewReader(body)),
	}
}

func notesFormVariables(t *testing.T, request *http.Request) url.Values {
	t.Helper()
	body, err := io.ReadAll(request.Body)
	if err != nil {
		t.Fatalf("read request body: %v", err)
	}
	form, err := url.ParseQuery(string(body))
	if err != nil {
		t.Fatalf("parse form %q: %v", string(body), err)
	}
	return form
}

func TestGetNotesTrayEmpty(t *testing.T) {
	client := newNotesTestClient(t)
	client.inner.GetHTTP().SetTransportOverride(notesRoundTrip(func(request *http.Request) (*http.Response, error) {
		form := notesFormVariables(t, request)
		if got := form.Get("doc_id"); got != "29891721373758621" {
			t.Errorf("doc_id = %q, want 29891721373758621", got)
		}
		if got := form.Get("fb_api_req_friendly_name"); got != "IGDInboxTrayQuery" {
			t.Errorf("friendly name = %q, want IGDInboxTrayQuery", got)
		}
		if got := form.Get("variables"); got != "{}" {
			t.Errorf("variables = %q, want {}", got)
		}
		return notesJSONResponse(`{"data":{"response":{"inbox_tray_items":[]}}}`), nil
	}))

	tray, err := client.GetNotesTray(context.Background())
	if err != nil {
		t.Fatalf("GetNotesTray: %v", err)
	}
	if tray.ProtocolVersion != ProtocolVersion {
		t.Errorf("protocol_version = %q, want %q", tray.ProtocolVersion, ProtocolVersion)
	}
	if tray.Items == nil {
		t.Error("items = nil, want empty slice")
	}
	if len(tray.Items) != 0 {
		t.Errorf("items = %d, want 0", len(tray.Items))
	}
}

func TestGetNotesTrayNormalizesItems(t *testing.T) {
	const responseBody = `{
		"data": {
			"response": {
				"inbox_tray_items": [
					{
						"inbox_tray_item_id": "tray-own",
						"inbox_tray_item_type": "note",
						"note_dict": {
							"audience": 0,
							"author_id": "17841400000000099",
							"created_at": 1765000000,
							"custom_theme": null,
							"is_emoji_only": false,
							"note_response_info": {"loot_note_response_info": null, "music_note_response_info": null, "note_pog_video_response_info": null},
							"note_style": 0,
							"text": "hello notes"
						},
						"pog_info": {
							"pog_style": "user",
							"pog_users": [{
								"id": "17841400000000099",
								"username": " alt.user ",
								"full_name": "Alt User",
								"interop_messaging_user_fbid": "555001",
								"profile_pic_url": "https://cdn.example.invalid/alt.jpg",
								"profile_pic_url_hd": "https://cdn.example.invalid/alt-hd.jpg"
							}]
						}
					},
					{
						"inbox_tray_item_id": "tray-other",
						"inbox_tray_item_type": "note",
						"note_dict": {
							"audience": 0,
							"author_id": "17841400000000042",
							"created_at": "1765000100",
							"is_emoji_only": true,
							"note_style": 0,
							"text": "from maya"
						},
						"pog_info": {
							"pog_style": "user",
							"pog_users": [{
								"id": "17841400000000042",
								"username": "maya.chen",
								"full_name": "Maya Chen",
								"interop_messaging_user_fbid": 555002,
								"profile_pic_url_hd": "https://cdn.example.invalid/maya-hd.jpg"
							}]
						}
					},
					{
						"inbox_tray_item_id": "tray-unknown",
						"inbox_tray_item_type": "story_ring"
					}
				]
			}
		}
	}`

	client := newNotesTestClient(t)
	client.inner.GetHTTP().SetTransportOverride(notesRoundTrip(func(*http.Request) (*http.Response, error) {
		return notesJSONResponse(responseBody), nil
	}))

	tray, err := client.GetNotesTray(context.Background())
	if err != nil {
		t.Fatalf("GetNotesTray: %v", err)
	}
	if len(tray.Items) != 3 {
		t.Fatalf("items = %d, want 3", len(tray.Items))
	}

	own := tray.Items[0]
	if own.TrayItemID != "tray-own" || own.Type != "note" || own.Text != "hello notes" {
		t.Errorf("own item = %+v, want tray-own/note/hello notes", own)
	}
	if own.Audience != 0 || own.NoteStyle != 0 || own.IsEmojiOnly {
		t.Errorf("own audience/style/emoji = %d/%d/%v, want 0/0/false", own.Audience, own.NoteStyle, own.IsEmojiOnly)
	}
	if own.CreatedAtMS != 1765000000000 {
		t.Errorf("own created_at_ms = %d, want 1765000000000", own.CreatedAtMS)
	}
	if own.Author == nil {
		t.Fatal("own author = nil, want pog user")
	}
	if own.Author.IGID != notesTestOwnIGID || own.Author.Username != "alt.user" || own.Author.Name != "Alt User" {
		t.Errorf("own author = %+v, want alt.user", own.Author)
	}
	if own.Author.FBID != 555001 {
		t.Errorf("own author fbid = %d, want 555001", own.Author.FBID)
	}
	if own.Author.AvatarURL != "https://cdn.example.invalid/alt-hd.jpg" {
		t.Errorf("own author avatar = %q, want hd url", own.Author.AvatarURL)
	}
	if !own.Author.IsViewer {
		t.Error("own author is_viewer = false, want true")
	}

	other := tray.Items[1]
	if other.Text != "from maya" || other.CreatedAtMS != 1765000100000 || !other.IsEmojiOnly {
		t.Errorf("other item = %+v, want from maya/1765000100000/emoji=true", other)
	}
	if other.Author == nil || other.Author.IsViewer || other.Author.FBID != 555002 {
		t.Errorf("other author = %+v, want maya fbid 555002 not viewer", other.Author)
	}

	unknown := tray.Items[2]
	if unknown.TrayItemID != "tray-unknown" || unknown.Type != "story_ring" || unknown.Text != "" || unknown.Author != nil {
		t.Errorf("unknown item = %+v, want tray-unknown/story_ring/empty/no author", unknown)
	}
}

func TestGetNotesTrayGraphQLError(t *testing.T) {
	client := newNotesTestClient(t)
	client.inner.GetHTTP().SetTransportOverride(notesRoundTrip(func(*http.Request) (*http.Response, error) {
		return notesJSONResponse(`{"data":null,"error":9999,"errorDescription":"boom"}`), nil
	}))

	tray, err := client.GetNotesTray(context.Background())
	if err == nil || !strings.Contains(err.Error(), "boom") {
		t.Errorf("error = %v, want boom", err)
	}
	if tray != nil {
		t.Errorf("tray = %+v, want nil", tray)
	}
}

func TestCreateNoteSendsVariablesAndNormalizes(t *testing.T) {
	const responseBody = `{
		"data": {
			"xdt_create_inbox_tray_item": {
				"inbox_tray_item": {
					"inbox_tray_item_id": "tray-new",
					"inbox_tray_item_type": "note",
					"note_dict": {
						"audience": 0,
						"author_id": "17841400000000099",
						"created_at": 1765000200,
						"is_emoji_only": false,
						"note_style": 0,
						"text": "hello notes"
					},
					"pog_info": {"pog_style": "user", "pog_users": [{"id": "17841400000000099", "username": "alt.user", "full_name": "Alt User", "interop_messaging_user_fbid": "555001", "profile_pic_url_hd": "https://cdn.example.invalid/alt-hd.jpg"}]}
				}
			}
		}
	}`

	client := newNotesTestClient(t)
	var mutationIDs []string
	client.inner.GetHTTP().SetTransportOverride(notesRoundTrip(func(request *http.Request) (*http.Response, error) {
		form := notesFormVariables(t, request)
		if got := form.Get("doc_id"); got != "29178303421838503" {
			t.Errorf("doc_id = %q, want 29178303421838503", got)
		}
		if got := form.Get("fb_api_req_friendly_name"); got != "usePolarisCreateInboxTrayItemSubmitMutation" {
			t.Errorf("friendly name = %q", got)
		}
		var variables struct {
			Input struct {
				ActorID          string `json:"actor_id"`
				ClientMutationID string `json:"client_mutation_id"`
				Audience         int    `json:"audience"`
				ItemType         string `json:"inbox_tray_item_type"`
				AdditionalParams struct {
					NoteCreateParams struct {
						NoteCreateInfo *string `json:"note_create_info"`
						NoteStyle      int     `json:"note_style"`
						Text           string  `json:"text"`
					} `json:"note_create_params"`
				} `json:"additional_params"`
			} `json:"input"`
		}
		if err := json.Unmarshal([]byte(form.Get("variables")), &variables); err != nil {
			t.Fatalf("variables %q: %v", form.Get("variables"), err)
		}
		raw := map[string]any{}
		if err := json.Unmarshal([]byte(form.Get("variables")), &raw); err != nil {
			t.Fatalf("raw variables: %v", err)
		}
		params := raw["input"].(map[string]any)["additional_params"].(map[string]any)["note_create_params"].(map[string]any)
		info, present := params["note_create_info"]
		if !present || info != nil {
			t.Errorf("note_create_info = %v present=%v, want explicit null", info, present)
		}
		input := variables.Input
		if input.ActorID != notesTestOwnIGID {
			t.Errorf("actor_id = %q, want %q", input.ActorID, notesTestOwnIGID)
		}
		if input.Audience != 0 || input.ItemType != "note" {
			t.Errorf("audience/type = %d/%q, want 0/note", input.Audience, input.ItemType)
		}
		if text := input.AdditionalParams.NoteCreateParams.Text; text != "hello notes" && text != "again" {
			t.Errorf("text = %q, want hello notes or again", text)
		}
		if input.AdditionalParams.NoteCreateParams.NoteStyle != 0 || input.AdditionalParams.NoteCreateParams.NoteCreateInfo != nil {
			t.Errorf("style/info = %d/%v, want 0/nil", input.AdditionalParams.NoteCreateParams.NoteStyle, input.AdditionalParams.NoteCreateParams.NoteCreateInfo)
		}
		mutationIDs = append(mutationIDs, input.ClientMutationID)
		return notesJSONResponse(responseBody), nil
	}))

	note, err := client.CreateNote(context.Background(), "hello notes")
	if err != nil {
		t.Fatalf("CreateNote: %v", err)
	}
	if note.TrayItemID != "tray-new" || note.Text != "hello notes" || note.CreatedAtMS != 1765000200000 {
		t.Errorf("note = %+v, want tray-new/hello notes/1765000200000", note)
	}
	if _, err := client.CreateNote(context.Background(), "again"); err != nil {
		t.Fatalf("second CreateNote: %v", err)
	}
	if len(mutationIDs) != 2 || mutationIDs[0] != "1" || mutationIDs[1] != "2" {
		t.Errorf("mutation ids = %v, want [1 2]", mutationIDs)
	}
}

func TestDeleteNoteSendsIDAndNormalizes(t *testing.T) {
	client := newNotesTestClient(t)
	client.inner.GetHTTP().SetTransportOverride(notesRoundTrip(func(request *http.Request) (*http.Response, error) {
		form := notesFormVariables(t, request)
		if got := form.Get("doc_id"); got != "28419182984337833" {
			t.Errorf("doc_id = %q, want 28419182984337833", got)
		}
		var variables struct {
			InboxTrayItemID string `json:"inbox_tray_item_id"`
		}
		if err := json.Unmarshal([]byte(form.Get("variables")), &variables); err != nil {
			t.Fatalf("variables: %v", err)
		}
		if variables.InboxTrayItemID != "tray-new" {
			t.Errorf("inbox_tray_item_id = %q, want tray-new", variables.InboxTrayItemID)
		}
		return notesJSONResponse(`{"data":{"xdt_delete_inbox_tray_item":null}}`), nil
	}))

	result, err := client.DeleteNote(context.Background(), "tray-new")
	if err != nil {
		t.Fatalf("DeleteNote: %v", err)
	}
	if result.TrayItemID != "tray-new" || !result.Deleted {
		t.Errorf("result = %+v, want tray-new/true", result)
	}
}

func TestDeleteNoteRejectsEmptyResponse(t *testing.T) {
	client := newNotesTestClient(t)
	client.inner.GetHTTP().SetTransportOverride(notesRoundTrip(func(*http.Request) (*http.Response, error) {
		return notesJSONResponse(`{"data":{}}`), nil
	}))

	if _, err := client.DeleteNote(context.Background(), "tray-new"); err == nil ||
		!strings.Contains(err.Error(), "empty delete") {
		t.Errorf("error = %v, want empty delete", err)
	}
}

func TestNotesValidation(t *testing.T) {
	var nilClient *Client
	if _, err := nilClient.CreateNote(context.Background(), "x"); err == nil ||
		!strings.Contains(err.Error(), "client is not initialized") {
		t.Errorf("nil client error = %v", err)
	}
	if _, err := nilClient.DeleteNote(context.Background(), "x"); err == nil ||
		!strings.Contains(err.Error(), "client is not initialized") {
		t.Errorf("nil client delete error = %v", err)
	}

	client := newNotesTestClient(t)
	client.inner.GetHTTP().SetTransportOverride(notesRoundTrip(func(*http.Request) (*http.Response, error) {
		t.Error("transport called for invalid input")
		return nil, nil
	}))
	if _, err := client.CreateNote(context.Background(), "  "); err == nil ||
		!strings.Contains(err.Error(), "note text is required") {
		t.Errorf("blank text error = %v, want note text is required", err)
	}
	if _, err := client.DeleteNote(context.Background(), "  "); err == nil ||
		!strings.Contains(err.Error(), "tray item ID is required") {
		t.Errorf("blank id error = %v, want tray item ID is required", err)
	}
}

func TestGetNotesTrayMusicNote(t *testing.T) {
	const responseBody = `{
		"data": {
			"response": {
				"inbox_tray_items": [
					{
						"inbox_tray_item_id": "tray-music",
						"inbox_tray_item_type": "note",
						"note_dict": {
							"audience": 0,
							"author_id": "17841400000000042",
							"created_at": 1765000300,
							"custom_theme": null,
							"is_emoji_only": false,
							"note_response_info": {
								"loot_note_response_info": null,
								"music_note_response_info": {
									"__typename": "XDTMusicNoteResponseInfo",
									"music_info": {
										"music_asset_info": {
											"audio_cluster_id": "12345",
											"cover_artwork_uri": "https://cdn.example.invalid/cover.jpg",
											"display_artist": "Example Artist",
											"is_explicit": true,
											"progressive_download_url": "https://cdn.example.invalid/preview.mp3",
											"title": "Example Song",
											"web_30s_preview_download_url": null
										},
										"music_consumption_info": {
											"audio_asset_start_time_in_ms": 11000,
											"should_mute_audio": false
										}
									}
								},
								"note_pog_video_response_info": null
							},
							"note_style": 1,
							"text": "caption"
						},
						"pog_info": {"pog_style": "user", "pog_users": [{"id": "17841400000000042", "username": "maya.chen", "full_name": "Maya Chen", "interop_messaging_user_fbid": "555002", "profile_pic_url_hd": "https://cdn.example.invalid/maya-hd.jpg"}]}
					},
					{
						"inbox_tray_item_id": "tray-style11",
						"inbox_tray_item_type": "note",
						"note_dict": {
							"audience": 0,
							"author_id": "17841400000000007",
							"created_at": 1765000400,
							"custom_theme": null,
							"is_emoji_only": false,
							"note_response_info": {"loot_note_response_info": null, "music_note_response_info": null, "note_pog_video_response_info": null},
							"note_style": 11,
							"text": ""
						},
						"pog_info": {"pog_style": "user", "pog_users": [{"id": "17841400000000007", "username": "theo", "full_name": "Theo", "interop_messaging_user_fbid": "555007"}]}
					}
				]
			}
		}
	}`

	client := newNotesTestClient(t)
	client.inner.GetHTTP().SetTransportOverride(notesRoundTrip(func(*http.Request) (*http.Response, error) {
		return notesJSONResponse(responseBody), nil
	}))

	tray, err := client.GetNotesTray(context.Background())
	if err != nil {
		t.Fatalf("GetNotesTray: %v", err)
	}
	if len(tray.Items) != 2 {
		t.Fatalf("items = %d, want 2", len(tray.Items))
	}

	music := tray.Items[0]
	if music.NoteStyle != 1 || music.Text != "caption" {
		t.Errorf("music item style/text = %d/%q, want 1/caption", music.NoteStyle, music.Text)
	}
	if music.Music == nil {
		t.Fatal("music = nil, want song info")
	}
	want := NoteMusicView{
		Title:           "Example Song",
		Artist:          "Example Artist",
		CoverArtworkURL: "https://cdn.example.invalid/cover.jpg",
		AudioURL:        "https://cdn.example.invalid/preview.mp3",
		AudioClusterID:  "12345",
		StartTimeMS:     11000,
		IsExplicit:      true,
	}
	if *music.Music != want {
		t.Errorf("music = %+v, want %+v", *music.Music, want)
	}
	if music.Author == nil || music.Author.IsViewer {
		t.Errorf("music author = %+v, want non-viewer maya", music.Author)
	}

	other := tray.Items[1]
	if other.NoteStyle != 11 || other.Text != "" || other.Music != nil {
		t.Errorf("style11 item = %+v, want style 11 empty text no music", other)
	}
}

func TestReplyToNoteSendsVariablesAndNormalizes(t *testing.T) {
	client := newNotesTestClient(t)
	called := false
	client.inner.GetHTTP().SetTransportOverride(notesRoundTrip(func(request *http.Request) (*http.Response, error) {
		called = true
		form := notesFormVariables(t, request)
		if got := form.Get("doc_id"); got != "35074735242169926" {
			t.Errorf("doc_id = %q, want 35074735242169926", got)
		}
		if got := form.Get("fb_api_req_friendly_name"); got != "usePolarisInboxTrayItemReplySubmitMutation" {
			t.Errorf("friendly name = %q", got)
		}
		var variables struct {
			Input struct {
				ActorID          string `json:"actor_id"`
				ClientMutationID string `json:"client_mutation_id"`
				NoteID           string `json:"note_id"`
				OtherUserIGID    string `json:"other_user_igid"`
				Text             string `json:"text"`
			} `json:"input"`
		}
		if err := json.Unmarshal([]byte(form.Get("variables")), &variables); err != nil {
			t.Fatalf("variables: %v", err)
		}
		input := variables.Input
		if input.ActorID != notesTestOwnIGID {
			t.Errorf("actor_id = %q, want %q", input.ActorID, notesTestOwnIGID)
		}
		if input.ClientMutationID != "1" {
			t.Errorf("client_mutation_id = %q, want 1", input.ClientMutationID)
		}
		if input.NoteID != "tray-42" || input.OtherUserIGID != "555007" || input.Text != "nice note" {
			t.Errorf("note/other/text = %q/%q/%q, want tray-42/555007/nice note", input.NoteID, input.OtherUserIGID, input.Text)
		}
		return notesJSONResponse(`{"data":{"xig_notes_reply":true}}`), nil
	}))

	result, err := client.ReplyToNote(context.Background(), "tray-42", "555007", "nice note")
	if err != nil {
		t.Fatalf("ReplyToNote: %v", err)
	}
	if !called {
		t.Fatal("transport was not called")
	}
	if !result.Sent || result.TrayItemID != "tray-42" || result.OtherUserIGID != "555007" {
		t.Errorf("result = %+v, want sent tray-42/555007", result)
	}
}

func TestReplyToNoteRejectsFalseAndInvalidInput(t *testing.T) {
	client := newNotesTestClient(t)
	called := false
	client.inner.GetHTTP().SetTransportOverride(notesRoundTrip(func(request *http.Request) (*http.Response, error) {
		called = true
		return notesJSONResponse(`{"data":{"xig_notes_reply":false}}`), nil
	}))
	if _, err := client.ReplyToNote(context.Background(), "tray-42", "555007", "hi"); err == nil {
		t.Error("false response: err = nil, want error")
	}
	if !called {
		t.Fatal("transport was not called for false-response case")
	}

	called = false
	for _, args := range [][3]string{
		{"", "555007", "hi"},
		{"tray-42", "", "hi"},
		{"tray-42", "555007", "  "},
	} {
		if _, err := client.ReplyToNote(context.Background(), args[0], args[1], args[2]); err == nil {
			t.Errorf("args %q/%q/%q: err = nil, want error", args[0], args[1], args[2])
		}
	}
	if called {
		t.Error("transport called for invalid input, want validation first")
	}
}

func noteReplyTestMessage(senderFBID int64, typename, eyebrow, caption, text string) *slidetypes.Message {
	return &slidetypes.Message{
		MessageID:   "mid.note1",
		SenderFBID:  senderFBID,
		TextBody:    text,
		ContentType: "INSTAGRAM_MESSAGING_NOTE_XMA",
		Content: slidetypes.MessageContentWrapper{
			TypeName: "SlideMessageXMAContent",
			Content: &slidetypes.MessageContentXMA{
				XMATextBody: text,
				XMA: &slidetypes.XMAContent{
					Typename:        typename,
					EyebrowText:     eyebrow,
					CaptionBodyText: caption,
				},
			},
		},
	}
}

func TestNoteReplyMessageNormalization(t *testing.T) {
	participants := map[int64]string{111: "Alex Rivera", 222: "Maya Chen"}

	outgoing := newMessageView(
		noteReplyTestMessage(111, "SlideMessageNoteXMA", "", "shipping today", "thanks!"),
		111, participants,
	)
	if outgoing.Kind != "text" || outgoing.Text != "thanks!" {
		t.Errorf("outgoing kind/text = %q/%q, want text/thanks!", outgoing.Kind, outgoing.Text)
	}
	if len(outgoing.Media) != 0 {
		t.Errorf("outgoing media = %+v, want none", outgoing.Media)
	}
	if outgoing.RepliedToMessageID != "" {
		t.Errorf("outgoing replied id = %q, want empty", outgoing.RepliedToMessageID)
	}
	quote := outgoing.RepliedToMessage
	if quote == nil {
		t.Fatal("outgoing quote = nil, want quoted note")
	}
	if quote.SenderFBID != 222 || quote.SenderName != "Maya Chen" || quote.IsFromViewer {
		t.Errorf("outgoing quote sender = %d/%q/viewer=%v, want 222/Maya Chen/false", quote.SenderFBID, quote.SenderName, quote.IsFromViewer)
	}
	if quote.Kind != "note" || quote.Text != "shipping today" {
		t.Errorf("outgoing quote = %q/%q, want note/shipping today", quote.Kind, quote.Text)
	}

	incoming := newMessageView(
		noteReplyTestMessage(222, "SlideMessageExpiredPlaceholderXMA", "This note expired", "It is gone", "nice"),
		111, participants,
	)
	if incoming.Kind != "text" || incoming.Text != "nice" {
		t.Errorf("incoming kind/text = %q/%q, want text/nice", incoming.Kind, incoming.Text)
	}
	if incoming.RepliedToMessage == nil {
		t.Fatal("incoming quote = nil, want quoted note")
	}
	q := incoming.RepliedToMessage
	if q.SenderFBID != 111 || !q.IsFromViewer {
		t.Errorf("incoming quote sender = %d/viewer=%v, want 111/true", q.SenderFBID, q.IsFromViewer)
	}
	if q.Kind != "note-expired" {
		t.Errorf("incoming quote kind = %q, want note-expired", q.Kind)
	}
	if q.Text != "This note expired. It is gone." {
		t.Errorf("incoming quote text = %q, want expired placeholder sentence", q.Text)
	}
}

func TestRegisterNotesDocs(t *testing.T) {
	want := map[string]string{
		"IGDInboxTrayQuery":                           "29891721373758621",
		"usePolarisCreateInboxTrayItemSubmitMutation": "29178303421838503",
		"usePolarisDeleteInboxTrayItemSubmitMutation": "28419182984337833",
		"usePolarisInboxTrayItemReplySubmitMutation":  "35074735242169926",
	}
	for name, docID := range want {
		doc, ok := graphql.GraphQLDocs[name]
		if !ok {
			t.Errorf("%s not registered", name)
			continue
		}
		if doc.DocID != docID {
			t.Errorf("%s doc_id = %q, want %q", name, doc.DocID, docID)
		}
		if doc.FriendlyName != name {
			t.Errorf("%s friendly name = %q, want %q", name, doc.FriendlyName, name)
		}
	}

	// Upstream entries must win: a pre-existing doc is never overwritten.
	graphql.GraphQLDocs["IGDInboxTrayQuery"] = graphql.GraphQLDoc{DocID: "sentinel", FriendlyName: "IGDInboxTrayQuery"}
	t.Cleanup(func() {
		delete(graphql.GraphQLDocs, "IGDInboxTrayQuery")
		registerNotesDocs()
	})
	registerNotesDocs()
	if got := graphql.GraphQLDocs["IGDInboxTrayQuery"].DocID; got != "sentinel" {
		t.Errorf("existing doc overwritten: got %q, want sentinel", got)
	}
}
