package igcore

import (
	"context"
	"errors"
	"strings"

	"go.mau.fi/mautrix-meta/pkg/messagix/graphql"
)

// Web GraphQL docs for Instagram chat themes. These are web-pinned doc IDs;
// recapture from the logged-in web client and update here if they rotate.
//
// Captured 2026-12-25 from a logged-in instagram.com session.
const (
	chatThemesOperation  = "IGDInboxInfoThemesDialogQuery"
	chatThemesDocID      = "28642704502069764"
	chatThemeUpdateOp    = "useIGDUpdateChatThemeOffMsysMutation"
	chatThemeUpdateDocID = "40992701023654377"
	DefaultChatThemeID   = "3259963564026002"
)

var chatThemeGraphQLDocs = map[string]graphql.GraphQLDoc{
	chatThemesOperation: {DocID: chatThemesDocID, FriendlyName: chatThemesOperation},
	chatThemeUpdateOp:   {DocID: chatThemeUpdateDocID, FriendlyName: chatThemeUpdateOp},
}

func init() {
	registerChatThemeDocs()
}

func registerChatThemeDocs() {
	for name, doc := range chatThemeGraphQLDocs {
		if _, exists := graphql.GraphQLDocs[name]; !exists {
			graphql.GraphQLDocs[name] = doc
		}
	}
}

// ChatThemeAssetView holds signed CDN URLs for a theme background.
type ChatThemeAssetView struct {
	URL1024 string `json:"url_1024,omitempty"`
	URL480  string `json:"url_480,omitempty"`
}

// ChatThemeEntryView is one selectable theme in the catalog.
type ChatThemeEntryView struct {
	ID                string                            `json:"id"`
	Name              string                            `json:"name"`
	Subtitle          string                            `json:"subtitle,omitempty"`
	IsDeprecated      bool                              `json:"is_deprecated,omitempty"`
	GradientColors    []string                          `json:"gradient_colors,omitempty"`
	IconURL           string                            `json:"icon_url,omitempty"`
	BackgroundAsset   *ChatThemeAssetView               `json:"background_asset,omitempty"`
	AlternativeThemes []ChatThemeCatalogAlternativeView `json:"alternative_themes,omitempty"`
}

// ChatThemeCatalogAlternativeView is the compact alternate variant returned
// alongside each catalog entry.
type ChatThemeCatalogAlternativeView struct {
	GradientColors  []string            `json:"gradient_colors,omitempty"`
	IconURL         string              `json:"icon_url,omitempty"`
	BackgroundAsset *ChatThemeAssetView `json:"background_asset,omitempty"`
}

// ChatThemeDataView is the resolved theme applied to a conversation, including
// colors and background assets for rendering the chat.
type ChatThemeDataView struct {
	ThemeID                               string              `json:"theme_id"`
	AppColorMode                          string              `json:"app_color_mode,omitempty"`
	FallbackColor                         string              `json:"fallback_color,omitempty"`
	GradientColors                        []string            `json:"gradient_colors,omitempty"`
	BottomGradientColor                   string              `json:"bottom_gradient_color,omitempty"`
	ThreadBackgroundColor                 string              `json:"thread_background_color,omitempty"`
	ThreadBackgroundAsset                 *ChatThemeAssetView `json:"thread_background_asset,omitempty"`
	IncomingMessageBubbleColor            string              `json:"incoming_message_bubble_color,omitempty"`
	InboundMessageTextColor               string              `json:"inbound_message_text_color,omitempty"`
	OutboundMessageTextColor              string              `json:"outbound_message_text_color,omitempty"`
	SecondaryTextColor                    string              `json:"secondary_text_color,omitempty"`
	NavigationBarColor                    string              `json:"navigation_bar_color,omitempty"`
	NavigationBarIconColor                string              `json:"navigation_bar_icon_color,omitempty"`
	NavigationBarTitleColor               string              `json:"navigation_bar_title_color,omitempty"`
	NavigationBarSubtitleColor            string              `json:"navigation_bar_subtitle_color,omitempty"`
	ComposerInputBackgroundColor          string              `json:"composer_input_background_color,omitempty"`
	ComposerPlaceholderTextColor          string              `json:"composer_placeholder_text_color,omitempty"`
	ComposerSecondaryButtonColor          string              `json:"composer_secondary_button_color,omitempty"`
	ComposerSendButtonColors              []string            `json:"composer_send_button_colors,omitempty"`
	SolidComposerBackgroundColor          string              `json:"solid_composer_background_color,omitempty"`
	SolidComposerBorderColor              string              `json:"solid_composer_border_color,omitempty"`
	EmphasisColors                        []string            `json:"emphasis_colors,omitempty"`
	EmphasizedActionColor                 string              `json:"emphasized_action_color,omitempty"`
	ReactionPillColor                     string              `json:"reaction_pill_color,omitempty"`
	QuotedIncomingMessageBubbleColor      string              `json:"quoted_incoming_message_bubble_color,omitempty"`
	ShouldShowIncomingMessageBubbleBorder bool                `json:"should_show_incoming_message_bubble_border,omitempty"`
	SolidSeparatorColor                   string              `json:"solid_separator_color,omitempty"`
	CornerRadius                          int                 `json:"corner_radius"`
	CustomizedThemeAsset                  any                 `json:"customized_theme_asset,omitempty"`
	AlternativeThemes                     []ChatThemeDataView `json:"alternative_themes,omitempty"`
}

// ChatThemesView is the catalog plus the conversation's active theme.
type ChatThemesView struct {
	ProtocolVersion string               `json:"protocol_version"`
	ThreadFBID      string               `json:"thread_fbid,omitempty"`
	Themes          []ChatThemeEntryView `json:"themes"`
	ThemeData       *ChatThemeDataView   `json:"theme_data,omitempty"`
}

// ChatThemeUpdateResult confirms a theme set or clear. ThemeData is nil when
// the conversation was returned to the Default (unset) theme.
type ChatThemeUpdateResult struct {
	ProtocolVersion string             `json:"protocol_version"`
	ThreadFBID      string             `json:"thread_fbid,omitempty"`
	ThemeData       *ChatThemeDataView `json:"theme_data,omitempty"`
}

// GetChatThemes fetches the selectable theme catalog and the active theme for
// a conversation. threadFBID is the short thread ID used by the web client.
func (c *Client) GetChatThemes(ctx context.Context, threadFBID string) (*ChatThemesView, error) {
	if c == nil || c.inner == nil {
		return nil, errors.New("client is not initialized")
	}
	threadFBID = strings.TrimSpace(threadFBID)
	if threadFBID == "" {
		return nil, errors.New("thread ID is required")
	}
	if _, err := c.bootstrap(ctx); err != nil {
		return nil, err
	}

	variables := chatThemesVariables{ThreadID: threadFBID}
	data, err := makeWebGraphQLRequest[*chatThemesData](ctx, c, chatThemesOperation, variables)
	if err != nil {
		return nil, err
	}
	if data == nil || data.Thread == nil {
		return nil, errors.New("Instagram returned an empty chat themes response")
	}

	view := &ChatThemesView{
		ProtocolVersion: ProtocolVersion,
		ThreadFBID:      threadFBID,
		Themes:          make([]ChatThemeEntryView, 0, len(data.Themes)),
	}
	if id := strings.TrimSpace(data.Thread.ID); id != "" {
		view.ThreadFBID = id
	}
	for _, entry := range data.Themes {
		view.Themes = append(view.Themes, normalizeChatThemeEntry(entry))
	}
	if data.Thread.ThemeData != nil {
		view.ThemeData = normalizeChatThemeData(data.Thread.ThemeData)
	}
	return view, nil
}

// SetChatTheme applies themeID to the conversation. threadIGID is the numeric
// thread IGID from ThreadView. Use ClearChatTheme (or DefaultChatThemeID) to
// unset the theme.
func (c *Client) SetChatTheme(ctx context.Context, threadIGID, themeID string) (*ChatThemeUpdateResult, error) {
	if c == nil || c.inner == nil {
		return nil, errors.New("client is not initialized")
	}
	threadIGID = strings.TrimSpace(threadIGID)
	themeID = strings.TrimSpace(themeID)
	if threadIGID == "" {
		return nil, errors.New("thread IGID is required")
	}
	if themeID == "" {
		return nil, errors.New("theme ID is required")
	}
	if _, err := c.bootstrap(ctx); err != nil {
		return nil, err
	}

	variables := chatThemeUpdateVariables{ThreadIGID: threadIGID, ThemeID: themeID}
	data, err := makeWebGraphQLRequest[*chatThemeUpdateData](ctx, c, chatThemeUpdateOp, variables)
	if err != nil {
		return nil, err
	}
	if data == nil || data.Updated == nil {
		return nil, errors.New("Instagram returned an empty chat theme update response")
	}

	result := &ChatThemeUpdateResult{
		ProtocolVersion: ProtocolVersion,
		ThreadFBID:      strings.TrimSpace(data.Updated.ID),
	}
	if data.Updated.ThemeData != nil {
		result.ThemeData = normalizeChatThemeData(data.Updated.ThemeData)
	}
	return result, nil
}

// ClearChatTheme removes the conversation's active theme by applying the
// Default theme ID.
func (c *Client) ClearChatTheme(ctx context.Context, threadIGID string) (*ChatThemeUpdateResult, error) {
	return c.SetChatTheme(ctx, threadIGID, DefaultChatThemeID)
}

type chatThemesVariables struct {
	ThreadID string `json:"threadId"`
}

type chatThemeUpdateVariables struct {
	ThreadIGID string `json:"ig_thread_igid"`
	ThemeID    string `json:"theme_id"`
}

type chatThemesData struct {
	Themes []chatThemeEntryWire `json:"direct_selectable_themes"`
	Thread *struct {
		ID        string             `json:"id"`
		ThemeData *chatThemeDataWire `json:"theme_data"`
	} `json:"ig_direct_viewer_thread_from_fbid"`
}

type chatThemeUpdateData struct {
	Updated *struct {
		ID        string             `json:"id"`
		ThemeData *chatThemeDataWire `json:"theme_data"`
	} `json:"direct_update_chat_theme"`
}

type chatThemeEntryWire struct {
	ID                string                            `json:"id"`
	IsDeprecated      bool                              `json:"is_deprecated"`
	Name              string                            `json:"name"`
	Subtitle          string                            `json:"subtitle"`
	GradientColors    []string                          `json:"gradient_colors"`
	IconURL           string                            `json:"icon_url"`
	BackgroundAsset   *chatThemeAssetWire               `json:"background_asset"`
	AlternativeThemes []chatThemeCatalogAlternativeWire `json:"alternative_themes"`
}

type chatThemeCatalogAlternativeWire struct {
	GradientColors  []string            `json:"gradient_colors"`
	IconURL         string              `json:"icon_url"`
	BackgroundAsset *chatThemeAssetWire `json:"background_asset"`
}

type chatThemeAssetWire struct {
	URL1024 string `json:"url_1024"`
	URL480  string `json:"url_480"`
}

type chatThemeDataWire struct {
	ThemeID                               string              `json:"theme_id"`
	AppColorMode                          string              `json:"app_color_mode"`
	FallbackColor                         string              `json:"fallback_color"`
	GradientColors                        []string            `json:"gradient_colors"`
	BottomGradientColor                   string              `json:"bottom_gradient_color"`
	ThreadBackgroundColor                 string              `json:"thread_background_color"`
	ThreadBackgroundAsset                 *chatThemeAssetWire `json:"thread_background_asset"`
	IncomingMessageBubbleColor            string              `json:"incoming_message_bubble_color"`
	InboundMessageTextColor               string              `json:"inbound_message_text_color"`
	OutboundMessageTextColor              string              `json:"outbound_message_text_color"`
	SecondaryTextColor                    string              `json:"secondary_text_color"`
	NavigationBarColor                    string              `json:"navigation_bar_color"`
	NavigationBarIconColor                string              `json:"navigation_bar_icon_color"`
	NavigationBarTitleColor               string              `json:"navigation_bar_title_color"`
	NavigationBarSubtitleColor            string              `json:"navigation_bar_subtitle_color"`
	ComposerInputBackgroundColor          string              `json:"composer_input_background_color"`
	ComposerPlaceholderTextColor          string              `json:"composer_placeholder_text_color"`
	ComposerSecondaryButtonColor          string              `json:"composer_secondary_button_color"`
	ComposerSendButtonColors              []string            `json:"composer_send_button_colors"`
	SolidComposerBackgroundColor          string              `json:"solid_composer_background_color"`
	SolidComposerBorderColor              string              `json:"solid_composer_border_color"`
	EmphasisColors                        []string            `json:"emphasis_colors"`
	EmphasizedActionColor                 string              `json:"emphasized_action_color"`
	ReactionPillColor                     string              `json:"reaction_pill_color"`
	QuotedIncomingMessageBubbleColor      string              `json:"quoted_incoming_message_bubble_color"`
	ShouldShowIncomingMessageBubbleBorder bool                `json:"should_show_incoming_message_bubble_border"`
	SolidSeparatorColor                   string              `json:"solid_separator_color"`
	CornerRadius                          int                 `json:"corner_radius"`
	CustomizedThemeAsset                  any                 `json:"customized_theme_asset"`
	AlternativeThemes                     []chatThemeDataWire `json:"alternative_themes"`
}

func normalizeChatThemeEntry(entry chatThemeEntryWire) ChatThemeEntryView {
	view := ChatThemeEntryView{
		ID:              strings.TrimSpace(entry.ID),
		Name:            strings.TrimSpace(entry.Name),
		Subtitle:        strings.TrimSpace(entry.Subtitle),
		IsDeprecated:    entry.IsDeprecated,
		GradientColors:  cleanChatThemeStrings(entry.GradientColors),
		IconURL:         strings.TrimSpace(entry.IconURL),
		BackgroundAsset: normalizeChatThemeAsset(entry.BackgroundAsset),
	}
	if len(entry.AlternativeThemes) > 0 {
		view.AlternativeThemes = make([]ChatThemeCatalogAlternativeView, 0, len(entry.AlternativeThemes))
		for _, alt := range entry.AlternativeThemes {
			view.AlternativeThemes = append(view.AlternativeThemes, ChatThemeCatalogAlternativeView{
				GradientColors:  cleanChatThemeStrings(alt.GradientColors),
				IconURL:         strings.TrimSpace(alt.IconURL),
				BackgroundAsset: normalizeChatThemeAsset(alt.BackgroundAsset),
			})
		}
	}
	return view
}

func normalizeChatThemeData(data *chatThemeDataWire) *ChatThemeDataView {
	if data == nil {
		return nil
	}
	view := &ChatThemeDataView{
		ThemeID:                               strings.TrimSpace(data.ThemeID),
		AppColorMode:                          strings.TrimSpace(data.AppColorMode),
		FallbackColor:                         strings.TrimSpace(data.FallbackColor),
		GradientColors:                        cleanChatThemeStrings(data.GradientColors),
		BottomGradientColor:                   strings.TrimSpace(data.BottomGradientColor),
		ThreadBackgroundColor:                 strings.TrimSpace(data.ThreadBackgroundColor),
		ThreadBackgroundAsset:                 normalizeChatThemeAsset(data.ThreadBackgroundAsset),
		IncomingMessageBubbleColor:            strings.TrimSpace(data.IncomingMessageBubbleColor),
		InboundMessageTextColor:               strings.TrimSpace(data.InboundMessageTextColor),
		OutboundMessageTextColor:              strings.TrimSpace(data.OutboundMessageTextColor),
		SecondaryTextColor:                    strings.TrimSpace(data.SecondaryTextColor),
		NavigationBarColor:                    strings.TrimSpace(data.NavigationBarColor),
		NavigationBarIconColor:                strings.TrimSpace(data.NavigationBarIconColor),
		NavigationBarTitleColor:               strings.TrimSpace(data.NavigationBarTitleColor),
		NavigationBarSubtitleColor:            strings.TrimSpace(data.NavigationBarSubtitleColor),
		ComposerInputBackgroundColor:          strings.TrimSpace(data.ComposerInputBackgroundColor),
		ComposerPlaceholderTextColor:          strings.TrimSpace(data.ComposerPlaceholderTextColor),
		ComposerSecondaryButtonColor:          strings.TrimSpace(data.ComposerSecondaryButtonColor),
		ComposerSendButtonColors:              cleanChatThemeStrings(data.ComposerSendButtonColors),
		SolidComposerBackgroundColor:          strings.TrimSpace(data.SolidComposerBackgroundColor),
		SolidComposerBorderColor:              strings.TrimSpace(data.SolidComposerBorderColor),
		EmphasisColors:                        cleanChatThemeStrings(data.EmphasisColors),
		EmphasizedActionColor:                 strings.TrimSpace(data.EmphasizedActionColor),
		ReactionPillColor:                     strings.TrimSpace(data.ReactionPillColor),
		QuotedIncomingMessageBubbleColor:      strings.TrimSpace(data.QuotedIncomingMessageBubbleColor),
		ShouldShowIncomingMessageBubbleBorder: data.ShouldShowIncomingMessageBubbleBorder,
		SolidSeparatorColor:                   strings.TrimSpace(data.SolidSeparatorColor),
		CornerRadius:                          data.CornerRadius,
		CustomizedThemeAsset:                  data.CustomizedThemeAsset,
	}
	if len(data.AlternativeThemes) > 0 {
		view.AlternativeThemes = make([]ChatThemeDataView, 0, len(data.AlternativeThemes))
		for i := range data.AlternativeThemes {
			if alt := normalizeChatThemeData(&data.AlternativeThemes[i]); alt != nil {
				view.AlternativeThemes = append(view.AlternativeThemes, *alt)
			}
		}
	}
	return view
}

func normalizeChatThemeAsset(asset *chatThemeAssetWire) *ChatThemeAssetView {
	if asset == nil {
		return nil
	}
	view := &ChatThemeAssetView{
		URL1024: strings.TrimSpace(asset.URL1024),
		URL480:  strings.TrimSpace(asset.URL480),
	}
	if view.URL1024 == "" && view.URL480 == "" {
		return nil
	}
	return view
}

func cleanChatThemeStrings(values []string) []string {
	if len(values) == 0 {
		return nil
	}
	cleaned := make([]string, len(values))
	for i, value := range values {
		cleaned[i] = strings.TrimSpace(value)
	}
	return cleaned
}
