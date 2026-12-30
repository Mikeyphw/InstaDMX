package igcore

import (
	"context"
	"encoding/json"
	"net/http"
	"strings"
	"testing"
)

const themesTestThreadFBID = "1120343610962924"
const themesTestThreadIGID = "340282366841710301281152783508607153132"

func TestGetChatThemesNormalizesCatalogAndActiveTheme(t *testing.T) {
	const responseBody = `{
		"data": {
			"direct_selectable_themes": [
				{
					"id": "2611746739279802",
					"is_deprecated": false,
					"name": "Glow Pup",
					"subtitle": "Art by Rafaela Mascaro",
					"gradient_colors": ["FF2000B3"],
					"icon_url": "https://cdn.example.invalid/glow-icon.jpg",
					"background_asset": {"url_1024": "https://cdn.example.invalid/glow-bg.jpg"},
					"alternative_themes": [{
						"gradient_colors": ["FFBEAFFF"],
						"icon_url": "https://cdn.example.invalid/glow-icon-dark.jpg",
						"background_asset": {"url_1024": "https://cdn.example.invalid/glow-bg-dark.jpg"}
					}]
				},
				{
					"id": "3259963564026002",
					"is_deprecated": false,
					"name": "Default",
					"subtitle": null,
					"gradient_colors": ["FFAA00FF", "FF00AAFF"],
					"icon_url": "",
					"background_asset": null,
					"alternative_themes": [{
						"gradient_colors": ["FFFFFFFF"],
						"icon_url": "",
						"background_asset": null
					}]
				}
			],
			"ig_direct_viewer_thread_from_fbid": {
				"id": "1120343610962924",
				"theme_data": {
					"theme_id": "2611746739279802",
					"app_color_mode": "NORMAL",
					"bottom_gradient_color": null,
					"corner_radius": -1,
					"customized_theme_asset": null,
					"fallback_color": "FF2000B3",
					"gradient_colors": ["FF2000B3"],
					"inbound_message_text_color": "FF000000",
					"incoming_message_bubble_color": "FFF5F5F5",
					"navigation_bar_color": "FFF0E5F5",
					"navigation_bar_icon_color": "FF000000",
					"navigation_bar_title_color": "FF000000",
					"navigation_bar_subtitle_color": "FF78737B",
					"outbound_message_text_color": "FFFFFFFF",
					"secondary_text_color": "FF000000",
					"should_show_incoming_message_bubble_border": false,
					"solid_separator_color": "40000000",
					"thread_background_asset": {
						"url_1024": "https://cdn.example.invalid/glow-bg.jpg",
						"url_480": "https://cdn.example.invalid/glow-bg-480.jpg"
					},
					"thread_background_color": "FFF2E0F8",
					"composer_input_background_color": "FFDDC0E8",
					"composer_placeholder_text_color": "FF2000B3",
					"composer_secondary_button_color": "FF000000",
					"composer_send_button_colors": [],
					"emphasis_colors": ["FF2000B3"],
					"emphasized_action_color": "FF2000B3",
					"quoted_incoming_message_bubble_color": "FFFAFAFA",
					"reaction_pill_color": "FFF5F5F5",
					"solid_composer_background_color": "FFF2E0F8",
					"solid_composer_border_color": null,
					"alternative_themes": [{
						"app_color_mode": "DARK",
						"fallback_color": "FF15FF00",
						"gradient_colors": ["FFBEAFFF"],
						"inbound_message_text_color": "FFFFFFFF",
						"incoming_message_bubble_color": "FF1F284A",
						"navigation_bar_color": "FF01010A",
						"navigation_bar_icon_color": "FFFFFFFF",
						"navigation_bar_title_color": "FFFFFFFF",
						"outbound_message_text_color": "FF000000",
						"secondary_text_color": "FFFFFFFF",
						"should_show_incoming_message_bubble_border": false,
						"solid_separator_color": "47FFFFFF",
						"thread_background_asset": {
							"url_1024": "https://cdn.example.invalid/glow-bg-dark.jpg",
							"url_480": "https://cdn.example.invalid/glow-bg-dark-480.jpg"
						},
						"thread_background_color": "FF12028F",
						"composer_input_background_color": "FF2A18CA",
						"composer_placeholder_text_color": "FFBEAFFF",
						"composer_secondary_button_color": "FFFFFFFF",
						"composer_send_button_colors": [],
						"emphasis_colors": ["FF15FF00"],
						"emphasized_action_color": "FF15FF00",
						"navigation_bar_subtitle_color": "FF808084",
						"quoted_incoming_message_bubble_color": "FF101425",
						"reaction_pill_color": "FF1F284A",
						"solid_composer_background_color": "FF12028F",
						"solid_composer_border_color": null
					}]
				}
			}
		}
	}`

	client := newNotesTestClient(t)
	client.inner.GetHTTP().SetTransportOverride(notesRoundTrip(func(request *http.Request) (*http.Response, error) {
		form := notesFormVariables(t, request)
		if got := form.Get("doc_id"); got != "28642704502069764" {
			t.Errorf("doc_id = %q, want 28642704502069764", got)
		}
		if got := form.Get("fb_api_req_friendly_name"); got != "IGDInboxInfoThemesDialogQuery" {
			t.Errorf("friendly name = %q, want IGDInboxInfoThemesDialogQuery", got)
		}
		var variables struct {
			ThreadID string `json:"threadId"`
		}
		if err := json.Unmarshal([]byte(form.Get("variables")), &variables); err != nil {
			t.Fatalf("variables %q: %v", form.Get("variables"), err)
		}
		if variables.ThreadID != themesTestThreadFBID {
			t.Errorf("threadId = %q, want %q", variables.ThreadID, themesTestThreadFBID)
		}
		return notesJSONResponse(responseBody), nil
	}))

	view, err := client.GetChatThemes(context.Background(), themesTestThreadFBID)
	if err != nil {
		t.Fatalf("GetChatThemes: %v", err)
	}
	if view.ProtocolVersion != ProtocolVersion {
		t.Errorf("protocol_version = %q, want %q", view.ProtocolVersion, ProtocolVersion)
	}
	if view.ThreadFBID != themesTestThreadFBID {
		t.Errorf("thread_fbid = %q, want %q", view.ThreadFBID, themesTestThreadFBID)
	}
	if len(view.Themes) != 2 {
		t.Fatalf("themes = %d, want 2", len(view.Themes))
	}

	glow := view.Themes[0]
	if glow.ID != "2611746739279802" || glow.Name != "Glow Pup" || glow.Subtitle != "Art by Rafaela Mascaro" {
		t.Errorf("glow = %+v, want Glow Pup with subtitle", glow)
	}
	if glow.IsDeprecated {
		t.Error("glow is_deprecated = true, want false")
	}
	if len(glow.GradientColors) != 1 || glow.GradientColors[0] != "FF2000B3" {
		t.Errorf("glow gradient_colors = %v, want [FF2000B3]", glow.GradientColors)
	}
	if glow.IconURL != "https://cdn.example.invalid/glow-icon.jpg" {
		t.Errorf("glow icon_url = %q", glow.IconURL)
	}
	if glow.BackgroundAsset == nil || glow.BackgroundAsset.URL1024 != "https://cdn.example.invalid/glow-bg.jpg" {
		t.Errorf("glow background_asset = %+v", glow.BackgroundAsset)
	}
	if len(glow.AlternativeThemes) != 1 {
		t.Fatalf("glow alternative_themes = %d, want 1", len(glow.AlternativeThemes))
	}
	if alt := glow.AlternativeThemes[0]; alt.IconURL != "https://cdn.example.invalid/glow-icon-dark.jpg" ||
		alt.BackgroundAsset == nil || alt.BackgroundAsset.URL1024 != "https://cdn.example.invalid/glow-bg-dark.jpg" {
		t.Errorf("glow alternative = %+v", alt)
	}

	def := view.Themes[1]
	if def.ID != "3259963564026002" || def.Name != "Default" || def.Subtitle != "" || def.IconURL != "" {
		t.Errorf("default theme = %+v, want no subtitle/icon", def)
	}
	if def.BackgroundAsset != nil {
		t.Errorf("default background_asset = %+v, want nil", def.BackgroundAsset)
	}
	if len(def.GradientColors) != 2 || def.GradientColors[0] != "FFAA00FF" || def.GradientColors[1] != "FF00AAFF" {
		t.Errorf("default gradient_colors = %v", def.GradientColors)
	}

	active := view.ThemeData
	if active == nil {
		t.Fatal("theme_data = nil, want active theme")
	}
	if active.ThemeID != "2611746739279802" || active.AppColorMode != "NORMAL" {
		t.Errorf("active = %+v, want Glow Pup NORMAL", active)
	}
	if active.CornerRadius != -1 || active.FallbackColor != "FF2000B3" {
		t.Errorf("active corner/fallback = %d/%q", active.CornerRadius, active.FallbackColor)
	}
	if active.BottomGradientColor != "" || active.SolidComposerBorderColor != "" {
		t.Errorf("nullable colors = %q/%q, want empty", active.BottomGradientColor, active.SolidComposerBorderColor)
	}
	if active.IncomingMessageBubbleColor != "FFF5F5F5" || active.OutboundMessageTextColor != "FFFFFFFF" {
		t.Errorf("bubble/text colors = %q/%q", active.IncomingMessageBubbleColor, active.OutboundMessageTextColor)
	}
	if active.NavigationBarColor != "FFF0E5F5" || active.NavigationBarSubtitleColor != "FF78737B" {
		t.Errorf("nav colors = %q/%q", active.NavigationBarColor, active.NavigationBarSubtitleColor)
	}
	if active.ComposerInputBackgroundColor != "FFDDC0E8" || active.ReactionPillColor != "FFF5F5F5" {
		t.Errorf("composer/reaction colors = %q/%q", active.ComposerInputBackgroundColor, active.ReactionPillColor)
	}
	if active.ThreadBackgroundAsset == nil ||
		active.ThreadBackgroundAsset.URL1024 != "https://cdn.example.invalid/glow-bg.jpg" ||
		active.ThreadBackgroundAsset.URL480 != "https://cdn.example.invalid/glow-bg-480.jpg" {
		t.Errorf("thread_background_asset = %+v", active.ThreadBackgroundAsset)
	}
	if len(active.AlternativeThemes) != 1 || active.AlternativeThemes[0].AppColorMode != "DARK" {
		t.Fatalf("active alternative_themes = %+v, want one DARK", active.AlternativeThemes)
	}
	dark := active.AlternativeThemes[0]
	if dark.IncomingMessageBubbleColor != "FF1F284A" || dark.ThreadBackgroundColor != "FF12028F" {
		t.Errorf("dark theme colors = %+v", dark)
	}
	if dark.ThreadBackgroundAsset == nil || dark.ThreadBackgroundAsset.URL480 != "https://cdn.example.invalid/glow-bg-dark-480.jpg" {
		t.Errorf("dark thread_background_asset = %+v", dark.ThreadBackgroundAsset)
	}
}

func TestGetChatThemesNullThemeData(t *testing.T) {
	client := newNotesTestClient(t)
	client.inner.GetHTTP().SetTransportOverride(notesRoundTrip(func(*http.Request) (*http.Response, error) {
		return notesJSONResponse(`{
			"data": {
				"direct_selectable_themes": [],
				"ig_direct_viewer_thread_from_fbid": {"id": "1120343610962924", "theme_data": null}
			}
		}`), nil
	}))

	view, err := client.GetChatThemes(context.Background(), themesTestThreadFBID)
	if err != nil {
		t.Fatalf("GetChatThemes: %v", err)
	}
	if view.ThemeData != nil {
		t.Errorf("theme_data = %+v, want nil", view.ThemeData)
	}
	if view.Themes == nil || len(view.Themes) != 0 {
		t.Errorf("themes = %#v, want empty slice", view.Themes)
	}
}

func TestSetChatThemeSendsVariablesAndNormalizes(t *testing.T) {
	const responseBody = `{
		"data": {
			"direct_update_chat_theme": {
				"id": "1120343610962924",
				"theme_data": {
					"theme_id": "2611746739279802",
					"app_color_mode": "NORMAL",
					"corner_radius": -1,
					"fallback_color": "FF2000B3",
					"gradient_colors": ["FF2000B3"],
					"thread_background_color": "FFF2E0F8",
					"thread_background_asset": {"url_1024": "https://cdn.example.invalid/glow-bg.jpg"},
					"alternative_themes": []
				}
			}
		}
	}`

	client := newNotesTestClient(t)
	client.inner.GetHTTP().SetTransportOverride(notesRoundTrip(func(request *http.Request) (*http.Response, error) {
		form := notesFormVariables(t, request)
		if got := form.Get("doc_id"); got != "40992701023654377" {
			t.Errorf("doc_id = %q, want 40992701023654377", got)
		}
		if got := form.Get("fb_api_req_friendly_name"); got != "useIGDUpdateChatThemeOffMsysMutation" {
			t.Errorf("friendly name = %q, want useIGDUpdateChatThemeOffMsysMutation", got)
		}
		var variables struct {
			ThreadIGID string `json:"ig_thread_igid"`
			ThemeID    string `json:"theme_id"`
		}
		if err := json.Unmarshal([]byte(form.Get("variables")), &variables); err != nil {
			t.Fatalf("variables %q: %v", form.Get("variables"), err)
		}
		if variables.ThreadIGID != themesTestThreadIGID || variables.ThemeID != "2611746739279802" {
			t.Errorf("variables = %+v", variables)
		}
		return notesJSONResponse(responseBody), nil
	}))

	result, err := client.SetChatTheme(context.Background(), themesTestThreadIGID, "2611746739279802")
	if err != nil {
		t.Fatalf("SetChatTheme: %v", err)
	}
	if result.ProtocolVersion != ProtocolVersion {
		t.Errorf("protocol_version = %q", result.ProtocolVersion)
	}
	if result.ThreadFBID != themesTestThreadFBID {
		t.Errorf("thread_fbid = %q, want %q", result.ThreadFBID, themesTestThreadFBID)
	}
	if result.ThemeData == nil || result.ThemeData.ThemeID != "2611746739279802" {
		t.Fatalf("theme_data = %+v, want Glow Pup", result.ThemeData)
	}
	if result.ThemeData.ThreadBackgroundAsset == nil || result.ThemeData.ThreadBackgroundAsset.URL1024 != "https://cdn.example.invalid/glow-bg.jpg" {
		t.Errorf("theme background = %+v", result.ThemeData.ThreadBackgroundAsset)
	}
}

func TestClearChatThemeUsesDefaultTheme(t *testing.T) {
	client := newNotesTestClient(t)
	client.inner.GetHTTP().SetTransportOverride(notesRoundTrip(func(request *http.Request) (*http.Response, error) {
		form := notesFormVariables(t, request)
		var variables struct {
			ThreadIGID string `json:"ig_thread_igid"`
			ThemeID    string `json:"theme_id"`
		}
		if err := json.Unmarshal([]byte(form.Get("variables")), &variables); err != nil {
			t.Fatalf("variables %q: %v", form.Get("variables"), err)
		}
		if variables.ThreadIGID != themesTestThreadIGID || variables.ThemeID != DefaultChatThemeID {
			t.Errorf("variables = %+v, want Default theme %s", variables, DefaultChatThemeID)
		}
		return notesJSONResponse(`{"data":{"direct_update_chat_theme":{"id":"1120343610962924","theme_data":null}}}`), nil
	}))

	result, err := client.ClearChatTheme(context.Background(), themesTestThreadIGID)
	if err != nil {
		t.Fatalf("ClearChatTheme: %v", err)
	}
	if result.ThemeData != nil {
		t.Errorf("theme_data = %+v, want nil", result.ThemeData)
	}
	if result.ThreadFBID != themesTestThreadFBID {
		t.Errorf("thread_fbid = %q, want %q", result.ThreadFBID, themesTestThreadFBID)
	}
}

func TestSetChatThemeValidation(t *testing.T) {
	client := newNotesTestClient(t)
	if _, err := client.SetChatTheme(context.Background(), "", "2611746739279802"); err == nil || !strings.Contains(err.Error(), "thread IGID") {
		t.Errorf("empty thread IGID error = %v", err)
	}
	if _, err := client.SetChatTheme(context.Background(), themesTestThreadIGID, ""); err == nil || !strings.Contains(err.Error(), "theme ID") {
		t.Errorf("empty theme ID error = %v", err)
	}
	if _, err := client.GetChatThemes(context.Background(), ""); err == nil || !strings.Contains(err.Error(), "thread ID") {
		t.Errorf("empty thread ID error = %v", err)
	}
}
