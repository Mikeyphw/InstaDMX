package igcore

import (
	"context"
	"errors"
	"strings"

	"go.mau.fi/mautrix-meta/pkg/instameow/slidetypes"
)

// ProfileView is the normalized form of PolarisProfilePageContentQuery. The
// pinned library only exposes the user's identity, photo, verification, and
// the viewer's friendship flags for that account.
type ProfileView struct {
	ProtocolVersion string `json:"protocol_version"`
	IGID            string `json:"ig_id"`
	FBID            int64  `json:"fbid"`
	Username        string `json:"username"`
	Name            string `json:"name"`
	AvatarURL       string `json:"avatar_url,omitempty"`
	IsVerified      bool   `json:"is_verified,omitempty"`
	Following       bool   `json:"following,omitempty"`
	Blocking        bool   `json:"blocking,omitempty"`
	IsRestricted    bool   `json:"is_restricted,omitempty"`
}

// GetProfile fetches the profile for igid through
// PolarisProfilePageContentQuery. igid is the account's Instagram profile ID,
// the same value carried by ParticipantView.IGID.
func (c *Client) GetProfile(ctx context.Context, igid string) (*ProfileView, error) {
	if c == nil || c.inner == nil {
		return nil, errors.New("client is not initialized")
	}

	igid = strings.TrimSpace(igid)
	if igid == "" {
		return nil, errors.New("profile IG ID is required")
	}

	if _, err := c.bootstrap(ctx); err != nil {
		return nil, err
	}

	c.rpcMu.Lock()
	response, err := c.inner.GetProfile(ctx, igid)
	c.rpcMu.Unlock()
	if err != nil {
		return nil, err
	}
	if response == nil || response.User == nil {
		return nil, errors.New("Instagram returned an empty profile")
	}

	return newProfileView(response.User), nil
}

func newProfileView(user *slidetypes.User) *ProfileView {
	blocking := user.FriendshipStatus.Blocking != nil && *user.FriendshipStatus.Blocking
	return &ProfileView{
		ProtocolVersion: ProtocolVersion,
		IGID:            strings.TrimSpace(user.ID),
		FBID:            user.InteropMessagingUserFBID,
		Username:        strings.TrimSpace(user.Username),
		Name:            strings.TrimSpace(user.FullName),
		AvatarURL:       strings.TrimSpace(user.ProfilePicURL),
		IsVerified:      user.IsVerified,
		Following:       user.FriendshipStatus.Following,
		Blocking:        blocking,
		IsRestricted:    user.FriendshipStatus.IsRestricted,
	}
}
