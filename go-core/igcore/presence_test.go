package igcore

import (
	"context"
	"encoding/json"
	"testing"

	"go.mau.fi/mautrix-meta/pkg/instameow/thrift"
	"go.mau.fi/mautrix-meta/pkg/instameow/thrift/requeststream"
)

func presenceTestFrame(t *testing.T, dataJSON string) []byte {
	t.Helper()
	started := requeststream.FlowStatus_Started
	payload := &requeststream.Payload{
		Response: &requeststream.StreamResponse{
			Delta: []*requeststream.StreamResponseDelta{
				{FlowStatus: &started},
				{Data: &requeststream.ResponseData{Bytes: []byte(dataJSON)}},
			},
		},
	}
	frame, err := thrift.Marshal(payload)
	if err != nil {
		t.Fatalf("marshal presence frame: %v", err)
	}
	return frame
}

func TestParsePresenceFrameUpdates(t *testing.T) {
	frame := presenceTestFrame(t, `{"publishId":"p1","publishType":1,"presenceUpdates":[`+
		`{"userId":"111","presenceStatus":2,"lastActiveTimeSeconds":1796895627},`+
		`{"userId":222,"presenceStatus":0,"lastActiveTimeSeconds":1796800000}]}`)

	updates, started := parsePresenceFrame(frame)
	if !started {
		t.Error("started = false, want true")
	}
	want := []PresenceUpdate{
		{FBID: 111, Status: 2, LastActiveSeconds: 1796895627},
		{FBID: 222, Status: 0, LastActiveSeconds: 1796800000},
	}
	if len(updates) != len(want) {
		t.Fatalf("updates = %v, want %v", updates, want)
	}
	for i := range want {
		if updates[i] != want[i] {
			t.Errorf("updates[%d] = %+v, want %+v", i, updates[i], want[i])
		}
	}
}

func TestParsePresenceFrameIgnoresGarbage(t *testing.T) {
	updates, started := parsePresenceFrame([]byte("not thrift"))
	if started {
		t.Error("started = true, want false")
	}
	if len(updates) != 0 {
		t.Errorf("updates = %v, want none", updates)
	}

	updates, _ = parsePresenceFrame(presenceTestFrame(t, `{"hello":1}`))
	if len(updates) != 0 {
		t.Errorf("updates = %v, want none for payload without presenceUpdates", updates)
	}
}

func decodeAmendment(t *testing.T, payload []byte) map[string]any {
	t.Helper()
	var decoded requeststream.Payload
	if err := thrift.Unmarshal(payload, &decoded); err != nil {
		t.Fatalf("unmarshal amendment payload: %v", err)
	}
	if decoded.Amend == nil {
		t.Fatalf("payload has no amend: %+v", decoded)
	}
	var body map[string]any
	if err := json.Unmarshal(decoded.Amend.Amendment, &body); err != nil {
		t.Fatalf("unmarshal amendment JSON: %v (%s)", err, decoded.Amend.Amendment)
	}
	return body
}

func TestPresenceContactsAmendmentShape(t *testing.T) {
	body := decodeAmendment(t, buildPresenceContactsAmendment([]int64{111, 222}))
	inner, ok := body["payload"].(map[string]any)["additionalContacts"].(map[string]any)["additionalContacts"].([]any)
	if !ok {
		t.Fatalf("body = %v, want payload.additionalContacts.additionalContacts list", body)
	}
	if len(inner) != 2 || inner[0] != float64(111) || inner[1] != float64(222) {
		t.Errorf("additionalContacts = %v, want [111 222]", inner)
	}
}

func TestPresenceReportAmendmentShape(t *testing.T) {
	body := decodeAmendment(t, buildPresenceReportAmendment("mut-1", true))
	args, ok := body["payload"].(map[string]any)["presenceReportingAmendment"].(map[string]any)["reportingArguments"].(map[string]any)
	if !ok {
		t.Fatalf("body = %v, want payload.presenceReportingAmendment.reportingArguments", body)
	}
	if args["availability"] != float64(1) {
		t.Errorf("availability = %v, want 1 (ACTIVE)", args["availability"])
	}
	if args["foregrounded"] != true {
		t.Errorf("foregrounded = %v, want true", args["foregrounded"])
	}
	if args["capabilities"] != "268435466" {
		t.Errorf("capabilities = %v, want 268435466", args["capabilities"])
	}
	if args["mutationId"] != "mut-1" {
		t.Errorf("mutationId = %v, want mut-1", args["mutationId"])
	}

	idleBody := decodeAmendment(t, buildPresenceReportAmendment("mut-idle", false))
	idleArgs, ok := idleBody["payload"].(map[string]any)["presenceReportingAmendment"].(map[string]any)["reportingArguments"].(map[string]any)
	if !ok {
		t.Fatalf("idle body = %v, want payload.presenceReportingAmendment.reportingArguments", idleBody)
	}
	if idleArgs["availability"] != float64(2) {
		t.Errorf("idle availability = %v, want 2 (IDLE)", idleArgs["availability"])
	}
	if idleArgs["foregrounded"] != false {
		t.Errorf("idle foregrounded = %v, want false", idleArgs["foregrounded"])
	}
	if idleArgs["mutationId"] != "mut-idle" {
		t.Errorf("idle mutationId = %v, want mut-idle", idleArgs["mutationId"])
	}
}

func TestPresenceInitPayloadShape(t *testing.T) {
	var decoded requeststream.Payload
	if err := thrift.Unmarshal(buildPresenceInitPayload("mut-2"), &decoded); err != nil {
		t.Fatalf("unmarshal init payload: %v", err)
	}
	if decoded.RequestBody == nil {
		t.Fatalf("payload has no request body: %+v", decoded)
	}
	var body map[string]any
	if err := json.Unmarshal(decoded.RequestBody.Body, &body); err != nil {
		t.Fatalf("unmarshal init JSON: %v", err)
	}
	if body["appFamily"] != float64(3) || body["pollingMode"] != float64(1) || body["publishEncoding"] != float64(2) {
		t.Errorf("init header = appFamily %v pollingMode %v publishEncoding %v, want 3/1/2", body["appFamily"], body["pollingMode"], body["publishEncoding"])
	}
	if body["appId"] != "936619743392459" {
		t.Errorf("appId = %v, want 936619743392459", body["appId"])
	}
	req, _ := body["presenceReportingRequest"].(map[string]any)
	if req["capabilities"] != "268435466" || req["mutationId"] != "mut-2" || req["availability"] != float64(2) {
		t.Errorf("presenceReportingRequest = %v, want capabilities 268435466, mutationId mut-2, availability 2", req)
	}
}

func TestRequestPresenceRegistersWithoutStream(t *testing.T) {
	client := newProfileTestClient(t)
	n, err := client.RequestPresence(context.Background(), []int64{111, 222, 222, 0})
	if err != nil {
		t.Fatalf("RequestPresence: %v", err)
	}
	if n != 2 {
		t.Errorf("newly registered = %d, want 2", n)
	}
	n, err = client.RequestPresence(context.Background(), []int64{111, 333})
	if err != nil {
		t.Fatalf("RequestPresence again: %v", err)
	}
	if n != 1 {
		t.Errorf("newly registered again = %d, want 1", n)
	}
}

func TestSetPresenceActiveTracksDesiredStateWithoutStream(t *testing.T) {
	client := newProfileTestClient(t)
	if err := client.SetPresenceActive(context.Background(), true); err != nil {
		t.Fatalf("SetPresenceActive(true): %v", err)
	}
	if !client.presenceStateValue().active {
		t.Error("presence active = false, want true")
	}
	if err := client.SetPresenceActive(context.Background(), false); err != nil {
		t.Fatalf("SetPresenceActive(false): %v", err)
	}
	if client.presenceStateValue().active {
		t.Error("presence active = true, want false")
	}

	canceled := false
	state := client.presenceStateValue()
	state.mu.Lock()
	state.active = true
	state.cancelSock = func() { canceled = true }
	state.mu.Unlock()

	if err := client.SetPresenceActive(context.Background(), false); err != nil {
		t.Fatalf("SetPresenceActive(false) with socket: %v", err)
	}
	if !canceled {
		t.Error("SetPresenceActive(false) did not cancel the running presence socket")
	}
}