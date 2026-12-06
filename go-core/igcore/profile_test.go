package igcore

import (
	"context"
	"io"
	"net/http"
	"strings"
	"testing"
)

type profileRoundTrip func(*http.Request) (*http.Response, error)

func (fn profileRoundTrip) RoundTrip(request *http.Request) (*http.Response, error) {
	return fn(request)
}

func TestGetProfileNormalizesPolarisProfilePageContent(t *testing.T) {
	const responseBody = `{
		"data": {
			"user": {
				"id": "17841400000000001",
				"interop_messaging_user_fbid": "111222333",
				"username": " maya.chen ",
				"full_name": "Maya Chen",
				"profile_pic_url": "https://cdn.example.invalid/maya.jpg",
				"is_verified": true,
				"friendship_status": {
					"following": true,
					"blocking": false,
					"is_restricted": true
				}
			},
			"viewer": {
				"id": "17841400000000002",
				"username": "viewer"
			}
		}
	}`

	client := newProfileTestClient(t)
	client.inner.GetHTTP().SetTransportOverride(profileRoundTrip(func(*http.Request) (*http.Response, error) {
		return &http.Response{
			StatusCode: http.StatusOK,
			Header:     http.Header{"Content-Type": []string{"application/json"}},
			Body:       io.NopCloser(strings.NewReader(responseBody)),
		}, nil
	}))

	profile, err := client.GetProfile(context.Background(), "17841400000000001")
	if err != nil {
		t.Fatalf("GetProfile: %v", err)
	}
	if profile.ProtocolVersion != ProtocolVersion {
		t.Errorf("protocol_version = %q, want %q", profile.ProtocolVersion, ProtocolVersion)
	}
	if profile.IGID != "17841400000000001" {
		t.Errorf("ig_id = %q, want 17841400000000001", profile.IGID)
	}
	if profile.FBID != 111222333 {
		t.Errorf("fbid = %d, want 111222333", profile.FBID)
	}
	if profile.Username != "maya.chen" {
		t.Errorf("username = %q, want maya.chen", profile.Username)
	}
	if profile.Name != "Maya Chen" {
		t.Errorf("name = %q, want Maya Chen", profile.Name)
	}
	if profile.AvatarURL != "https://cdn.example.invalid/maya.jpg" {
		t.Errorf("avatar_url = %q, want the profile picture", profile.AvatarURL)
	}
	if !profile.IsVerified {
		t.Error("is_verified = false, want true")
	}
	if !profile.Following || profile.Blocking || !profile.IsRestricted {
		t.Errorf("friendship flags = following %v blocking %v restricted %v, want true false true",
			profile.Following, profile.Blocking, profile.IsRestricted)
	}
}

func TestGetProfileValidation(t *testing.T) {
	var nilClient *Client
	if _, err := nilClient.GetProfile(context.Background(), "42"); err == nil ||
		!strings.Contains(err.Error(), "client is not initialized") {
		t.Errorf("nil client error = %v", err)
	}

	client := newProfileTestClient(t)
	if _, err := client.GetProfile(context.Background(), "  "); err == nil ||
		!strings.Contains(err.Error(), "profile IG ID is required") {
		t.Errorf("blank profile IG ID error = %v", err)
	}
}

func TestGetProfileRejectsEmptyUser(t *testing.T) {
	client := newProfileTestClient(t)
	client.inner.GetHTTP().SetTransportOverride(profileRoundTrip(func(*http.Request) (*http.Response, error) {
		return &http.Response{
			StatusCode: http.StatusOK,
			Header:     http.Header{"Content-Type": []string{"application/json"}},
			Body:       io.NopCloser(strings.NewReader(`{"data":{"user":null}}`)),
		}, nil
	}))

	if _, err := client.GetProfile(context.Background(), "42"); err == nil ||
		!strings.Contains(err.Error(), "empty profile") {
		t.Errorf("empty profile error = %v", err)
	}
}

// newProfileTestClient skips the inbox bootstrap so the profile request can run
// against a transport override without a live session.
func newProfileTestClient(t *testing.T) *Client {
	t.Helper()
	cs, err := ParseCookies([]byte(`{"sessionid":"session","csrftoken":"csrf","ds_user_id":"42"}`))
	if err != nil {
		t.Fatalf("ParseCookies: %v", err)
	}
	client, err := New(cs, Options{})
	if err != nil {
		t.Fatalf("New: %v", err)
	}
	t.Cleanup(client.Close)
	client.bootstrapped = true
	client.ownFBID = 42
	return client
}
