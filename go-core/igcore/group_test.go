package igcore

import (
	"context"
	"encoding/json"
	"fmt"
	"strings"
	"testing"

	"go.mau.fi/mautrix-meta/pkg/instameow"
	"go.mau.fi/mautrix-meta/pkg/instameow/slidetypes"
)

func TestBuildCreateGroupRequest(t *testing.T) {
	request, ids, err := buildCreateGroupRequest([]string{" 2001 ", "2002", "2001", "", "  "}, "otid-group-1")
	if err != nil {
		t.Fatalf("buildCreateGroupRequest: %v", err)
	}
	if len(ids) != 2 || ids[0] != "2001" || ids[1] != "2002" {
		t.Errorf("cleaned ids = %v, want [2001 2002]", ids)
	}
	if len(request.RecipientFBIDs) != 2 || request.RecipientFBIDs[0] != "2001" || request.RecipientFBIDs[1] != "2002" {
		t.Errorf("recipient_eimu_fbids = %v, want [2001 2002]", request.RecipientFBIDs)
	}
	if request.OfflineThreadingID != "otid-group-1" {
		t.Errorf("offline_threading_id = %q, want otid-group-1", request.OfflineThreadingID)
	}
	if request.EntryPoint != nil {
		t.Errorf("entry_point = %v, want nil", request.EntryPoint)
	}

	data, err := json.Marshal(request)
	if err != nil {
		t.Fatalf("marshal request: %v", err)
	}
	for _, want := range []string{
		`"recipient_eimu_fbids":["2001","2002"]`,
		`"offline_threading_id":"otid-group-1"`,
		`"entry_point":null`,
	} {
		if !strings.Contains(string(data), want) {
			t.Errorf("request JSON %s does not contain %s", data, want)
		}
	}

	generated, _, err := buildCreateGroupRequest([]string{"2001", "2002"}, "")
	if err != nil {
		t.Fatalf("buildCreateGroupRequest generated otid: %v", err)
	}
	if generated.OfflineThreadingID == "" {
		t.Error("generated otid is empty")
	}
}

func TestBuildCreateGroupRequestValidation(t *testing.T) {
	tooMany := make([]string, 0, MaxGroupRecipients+1)
	for i := 0; i <= MaxGroupRecipients; i++ {
		tooMany = append(tooMany, fmt.Sprintf("9%04d", i))
	}

	for _, test := range []struct {
		name       string
		recipients []string
		want       string
	}{
		{name: "no recipients", recipients: nil, want: "at least 2 recipients"},
		{name: "one recipient", recipients: []string{"2001"}, want: "at least 2 recipients"},
		{name: "duplicates collapse", recipients: []string{"2001", " 2001 "}, want: "at least 2 recipients"},
		{name: "too many recipients", recipients: tooMany, want: "the maximum is 250"},
		{name: "non-numeric recipient", recipients: []string{"2001", "maya"}, want: "must be numeric"},
	} {
		t.Run(test.name, func(t *testing.T) {
			if _, _, err := buildCreateGroupRequest(test.recipients, "otid-1"); err == nil || !strings.Contains(err.Error(), test.want) {
				t.Errorf("error = %v, want %q", err, test.want)
			}
		})
	}
}

func TestNewCreateGroupResult(t *testing.T) {
	request, ids, err := buildCreateGroupRequest([]string{"2001", "2002"}, "otid-group-1")
	if err != nil {
		t.Fatalf("buildCreateGroupRequest: %v", err)
	}
	response := &slidetypes.CreateGroupResponse{}
	response.Data.ID = "7001"
	response.Data.Thread = &slidetypes.FolderOnlyThread{
		ID:            "7001",
		ThreadKey:     "7001",
		ThreadSubtype: "IGD_GROUP",
		SystemFolder:  "INBOX",
		Folder:        "PRIMARY",
	}

	result := newCreateGroupResult(request, ids, response)
	if result.ThreadFBID != "7001" || result.ThreadID != "7001" {
		t.Errorf("thread ids = fbid %q id %q, want 7001", result.ThreadFBID, result.ThreadID)
	}
	if result.Folder != "PRIMARY" {
		t.Errorf("folder = %q, want PRIMARY", result.Folder)
	}
	if result.OfflineThreadingID != "otid-group-1" {
		t.Errorf("offline_threading_id = %q", result.OfflineThreadingID)
	}
	if len(result.RecipientFBIDs) != 2 || result.RecipientFBIDs[0] != "2001" || result.RecipientFBIDs[1] != "2002" {
		t.Errorf("recipient_fbids = %v, want [2001 2002]", result.RecipientFBIDs)
	}
	if result.ThreadTitle != "" {
		t.Errorf("thread_title = %q, want empty before mailbox reload", result.ThreadTitle)
	}
}

func TestFindCreatedGroupThread(t *testing.T) {
	mailbox := &MailboxView{Threads: []ThreadView{
		{ID: "7000", ThreadFBID: "7000", ThreadKey: 7000, Title: "Other crew"},
		{
			ID:         "7010",
			ThreadFBID: "7001",
			ThreadKey:  7001,
			Title:      "Design crew",
			Folder:     "PRIMARY",
			Participants: []ParticipantView{
				{IGID: "2001", FBID: 2001, Username: "maya"},
				{IGID: "2002", FBID: 2002, Username: "dev"},
			},
		},
	}}

	thread, ok := findCreatedGroupThread(mailbox, "7001")
	if !ok {
		t.Fatal("created group not found by thread FBID")
	}
	result := &CreateGroupResult{ThreadID: "7001", ThreadFBID: "7001"}
	applyCreatedGroupThread(result, thread)
	if result.ThreadID != "7010" {
		t.Errorf("thread_id = %q, want inbox short id 7010", result.ThreadID)
	}
	if result.ThreadTitle != "Design crew" {
		t.Errorf("thread_title = %q, want Design crew", result.ThreadTitle)
	}
	if result.Folder != "PRIMARY" {
		t.Errorf("folder = %q, want PRIMARY", result.Folder)
	}
	if len(result.Participants) != 2 || result.Participants[0].IGID != "2001" || result.Participants[1].Username != "dev" {
		t.Errorf("participants = %+v", result.Participants)
	}

	if _, ok := findCreatedGroupThread(mailbox, "9999"); ok {
		t.Error("unknown thread matched")
	}
}

func TestNormalizeGroupEdits(t *testing.T) {
	threadID, title, err := normalizeGroupTitle(" group-1 ", " Design crew ")
	if err != nil {
		t.Fatalf("normalizeGroupTitle: %v", err)
	}
	if threadID != "group-1" || title != "Design crew" {
		t.Errorf("normalized title = (%q, %q), want (group-1, Design crew)", threadID, title)
	}
	if _, _, err := normalizeGroupTitle("group-1", "  "); err == nil || !strings.Contains(err.Error(), "title is required") {
		t.Errorf("empty title error = %v", err)
	}
	if _, _, err := normalizeGroupTitle(" ", "Design crew"); err == nil || !strings.Contains(err.Error(), "thread ID is required") {
		t.Errorf("empty thread error = %v", err)
	}

	threadID, avatar, err := normalizeGroupAvatar(" group-1 ", []byte{0xFF, 0xD8, 0xFF})
	if err != nil {
		t.Fatalf("normalizeGroupAvatar: %v", err)
	}
	if threadID != "group-1" || len(avatar) != 3 || avatar[0] != 0xFF {
		t.Errorf("normalized avatar = (%q, %v)", threadID, avatar)
	}
	if _, _, err := normalizeGroupAvatar("group-1", nil); err == nil || !strings.Contains(err.Error(), "avatar image is empty") {
		t.Errorf("empty avatar error = %v", err)
	}
	if _, _, err := normalizeGroupAvatar("", []byte{0xFF}); err == nil || !strings.Contains(err.Error(), "thread ID is required") {
		t.Errorf("empty avatar thread error = %v", err)
	}

	request, ids, err := buildModifyAdminsRequest(" group-1 ", []string{" 2001 ", "", "2002", "2001"})
	if err != nil {
		t.Fatalf("buildModifyAdminsRequest: %v", err)
	}
	if request.ThreadID != "group-1" {
		t.Errorf("thread_fbid = %q, want group-1", request.ThreadID)
	}
	if len(request.UserIGIDs) != 2 || request.UserIGIDs[0] != "2001" || request.UserIGIDs[1] != "2002" {
		t.Errorf("user_igids = %v, want [2001 2002]", request.UserIGIDs)
	}
	if len(ids) != 2 || ids[1] != "2002" {
		t.Errorf("cleaned ids = %v", ids)
	}
	if _, _, err := buildModifyAdminsRequest("group-1", []string{" ", ""}); err == nil || !strings.Contains(err.Error(), "at least one user IG ID") {
		t.Errorf("empty admins error = %v", err)
	}
	if _, _, err := buildModifyAdminsRequest(" ", []string{"2001"}); err == nil || !strings.Contains(err.Error(), "thread ID is required") {
		t.Errorf("empty admins thread error = %v", err)
	}
}

func TestNormalizeGroupAdminResults(t *testing.T) {
	addResult := newAddAdminsResult("group-1", []string{"2001"}, &slidetypes.AddAdminsResponse{
		Thread: slidetypes.AdminListThread{
			ID:           "group-1",
			AdminUserIDs: []string{" 2001 ", "2002", "2001", ""},
		},
	})
	if addResult.ThreadID != "group-1" {
		t.Errorf("add result = %+v", addResult)
	}
	if len(addResult.AddedUserIGIDs) != 1 || addResult.AddedUserIGIDs[0] != "2001" {
		t.Errorf("added_user_ig_ids = %v, want [2001]", addResult.AddedUserIGIDs)
	}
	if len(addResult.AdminUserIDs) != 2 || addResult.AdminUserIDs[0] != "2001" || addResult.AdminUserIDs[1] != "2002" {
		t.Errorf("admin_user_ids = %v, want [2001 2002]", addResult.AdminUserIDs)
	}
	if addResult.ResponseThreadID != "group-1" {
		t.Errorf("response_thread_id = %q, want group-1", addResult.ResponseThreadID)
	}

	removeResult := newRemoveAdminsResult("group-1", []string{"2002"}, &slidetypes.RemoveAdminsResponse{
		Thread: slidetypes.AdminListThread{
			ID:           "group-1",
			AdminUserIDs: []string{"2001"},
		},
	})
	if len(removeResult.RemovedUserIGIDs) != 1 || removeResult.RemovedUserIGIDs[0] != "2002" {
		t.Errorf("removed_user_ig_ids = %v, want [2002]", removeResult.RemovedUserIGIDs)
	}
	if len(removeResult.AdminUserIDs) != 1 || removeResult.AdminUserIDs[0] != "2001" {
		t.Errorf("admin_user_ids = %v, want [2001]", removeResult.AdminUserIDs)
	}
}

func TestGroupValidation(t *testing.T) {
	var nilClient *Client
	if _, err := nilClient.CreateGroup(context.Background(), []string{"2001", "2002"}, "", ""); err == nil || !strings.Contains(err.Error(), "client is not initialized") {
		t.Errorf("nil client create error = %v", err)
	}
	if _, err := nilClient.EditGroupTitle(context.Background(), "group-1", "Design crew"); err == nil || !strings.Contains(err.Error(), "client is not initialized") {
		t.Errorf("nil client title error = %v", err)
	}
	if _, err := nilClient.EditGroupAvatar(context.Background(), "group-1", []byte{0xFF}); err == nil || !strings.Contains(err.Error(), "client is not initialized") {
		t.Errorf("nil client avatar error = %v", err)
	}
	if _, err := nilClient.RemoveGroupAvatar(context.Background(), "group-1"); err == nil || !strings.Contains(err.Error(), "client is not initialized") {
		t.Errorf("nil client remove avatar error = %v", err)
	}
	if _, err := nilClient.AddAdmins(context.Background(), "group-1", []string{"2001"}); err == nil || !strings.Contains(err.Error(), "client is not initialized") {
		t.Errorf("nil client add admins error = %v", err)
	}
	if _, err := nilClient.RemoveAdmins(context.Background(), "group-1", []string{"2001"}); err == nil || !strings.Contains(err.Error(), "client is not initialized") {
		t.Errorf("nil client remove admins error = %v", err)
	}

	client := &Client{inner: &instameow.Client{}}
	if _, err := client.CreateGroup(context.Background(), []string{"2001"}, "", ""); err == nil || !strings.Contains(err.Error(), "at least 2 recipients") {
		t.Errorf("one recipient error = %v", err)
	}
	if _, err := client.EditGroupTitle(context.Background(), "", "Design crew"); err == nil || !strings.Contains(err.Error(), "thread ID is required") {
		t.Errorf("empty title thread error = %v", err)
	}
	if _, err := client.EditGroupTitle(context.Background(), "group-1", " "); err == nil || !strings.Contains(err.Error(), "title is required") {
		t.Errorf("empty title error = %v", err)
	}
	if _, err := client.EditGroupAvatar(context.Background(), "", []byte{0xFF}); err == nil || !strings.Contains(err.Error(), "thread ID is required") {
		t.Errorf("empty avatar thread error = %v", err)
	}
	if _, err := client.EditGroupAvatar(context.Background(), "group-1", nil); err == nil || !strings.Contains(err.Error(), "avatar image is empty") {
		t.Errorf("empty avatar error = %v", err)
	}
	if _, err := client.RemoveGroupAvatar(context.Background(), " "); err == nil || !strings.Contains(err.Error(), "thread ID is required") {
		t.Errorf("empty remove avatar thread error = %v", err)
	}
	if _, err := client.AddAdmins(context.Background(), "", []string{"2001"}); err == nil || !strings.Contains(err.Error(), "thread ID is required") {
		t.Errorf("empty add admins thread error = %v", err)
	}
	if _, err := client.AddAdmins(context.Background(), "group-1", nil); err == nil || !strings.Contains(err.Error(), "user IG ID") {
		t.Errorf("empty add admins users error = %v", err)
	}
	if _, err := client.RemoveAdmins(context.Background(), "group-1", []string{" "}); err == nil || !strings.Contains(err.Error(), "user IG ID") {
		t.Errorf("empty remove admins users error = %v", err)
	}
}
