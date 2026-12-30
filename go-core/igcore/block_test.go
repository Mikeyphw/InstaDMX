package igcore

import (
	"context"
	"encoding/json"
	"io"
	"net/http"
	"strings"
	"testing"
)

func TestSetUserBlockedSendsBlockMutationsAndNormalizesResult(t *testing.T) {
	cases := []struct {
		name        string
		blocked     bool
		operation   string
		responseKey string
	}{
		{name: "block", blocked: true, operation: "IGDBlockUserDialogOffMsysMutation", responseKey: "xdt_block_v2"},
		{name: "unblock", blocked: false, operation: "IGDBlockUserDialogOffMsysUnblockMutation", responseKey: "xdt_unblock"},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			client := newProfileTestClient(t)
			client.inner.GetHTTP().SetTransportOverride(profileRoundTrip(func(request *http.Request) (*http.Response, error) {
				if err := request.ParseForm(); err != nil {
					t.Fatalf("parse form: %v", err)
				}
				if got := request.Header.Get("x-fb-friendly-name"); got != tc.operation {
					t.Errorf("x-fb-friendly-name = %q, want %q", got, tc.operation)
				}
				var variables map[string]any
				if err := json.Unmarshal([]byte(request.Form.Get("variables")), &variables); err != nil {
					t.Fatalf("decode variables: %v", err)
				}
				if got := variables["target_user_id"]; got != "17841400000000001" {
					t.Errorf("target_user_id = %v, want 17841400000000001", got)
				}
				if tc.blocked && variables["surface"] != "direct_thread_info" {
					t.Errorf("surface = %v, want direct_thread_info", variables["surface"])
				}
				if !tc.blocked {
					if _, ok := variables["surface"]; ok {
						t.Errorf("unblock should not set surface, got %v", variables)
					}
				}
				return &http.Response{
					StatusCode: http.StatusOK,
					Header:     http.Header{"Content-Type": []string{"application/json"}},
					Body:       io.NopCloser(strings.NewReader(`{"data":{"` + tc.responseKey + `":true}}`)),
				}, nil
			}))

			result, err := client.SetUserBlocked(context.Background(), " 17841400000000001 ", tc.blocked)
			if err != nil {
				t.Fatalf("SetUserBlocked: %v", err)
			}
			if result.ProtocolVersion != ProtocolVersion {
				t.Errorf("protocol_version = %q, want %q", result.ProtocolVersion, ProtocolVersion)
			}
			if result.IGID != "17841400000000001" {
				t.Errorf("ig_id = %q, want 17841400000000001", result.IGID)
			}
			if result.Blocked != tc.blocked {
				t.Errorf("blocked = %v, want %v", result.Blocked, tc.blocked)
			}
		})
	}
}

func TestSetUserBlockedValidation(t *testing.T) {
	var nilClient *Client
	if _, err := nilClient.SetUserBlocked(context.Background(), "42", true); err == nil ||
		!strings.Contains(err.Error(), "client is not initialized") {
		t.Errorf("nil client error = %v", err)
	}

	client := newProfileTestClient(t)
	if _, err := client.SetUserBlocked(context.Background(), "  ", true); err == nil ||
		!strings.Contains(err.Error(), "target IG ID is required") {
		t.Errorf("blank target IG ID error = %v", err)
	}
}
