package mobile

import (
	"strings"
	"testing"

	"github.com/goldrift/instadm/go-core/igcore"
)

const fakeCookies = "sessionid=fake; csrftoken=fake; ds_user_id=1"

func TestNewRejectsEmptyCookies(t *testing.T) {
	if _, err := New(""); err == nil || !strings.Contains(err.Error(), "cookie input is empty") {
		t.Errorf("error = %v, want empty cookie error", err)
	}
	if _, err := New("sessionid=fake"); err == nil || !strings.Contains(err.Error(), "missing required") {
		t.Errorf("error = %v, want missing cookie error", err)
	}
}

func TestUserAgent(t *testing.T) {
	got := UserAgent()
	if got != igcore.UserAgent {
		t.Errorf("UserAgent() = %q, want %q", got, igcore.UserAgent)
	}
	if !strings.HasPrefix(got, "Mozilla/5.0 ") || !strings.Contains(got, "Chrome/") {
		t.Errorf("UserAgent() = %q, want Chrome browser UA", got)
	}
}

func TestExportCookiesJSON(t *testing.T) {
	client, err := New(fakeCookies)
	if err != nil {
		t.Fatalf("New: %v", err)
	}
	defer client.Close()

	exported, err := client.ExportCookiesJSON()
	if err != nil {
		t.Fatalf("ExportCookiesJSON: %v", err)
	}
	if _, err := igcore.ParseCookies([]byte(exported)); err != nil {
		t.Errorf("exported cookies are not parseable: %v", err)
	}
}

func TestSyncStateJSONRoundTripAndValidation(t *testing.T) {
	client, err := New(fakeCookies)
	if err != nil {
		t.Fatalf("New: %v", err)
	}
	defer client.Close()

	if _, err := client.ExportSyncStateJSON(); err == nil {
		t.Fatal("ExportSyncStateJSON on fresh client succeeded, want error")
	}
	if err := client.LoadSyncStateJSON("not-json"); err == nil {
		t.Fatal("LoadSyncStateJSON accepted invalid JSON")
	}

	input := `{"version":1,"seq_id":1234,"seq_id_ts_ms":1730000000000,"own_fbid":55,"own_ig_id":"1"}`
	if err := client.LoadSyncStateJSON(input); err != nil {
		t.Fatalf("LoadSyncStateJSON: %v", err)
	}
	exported, err := client.ExportSyncStateJSON()
	if err != nil {
		t.Fatalf("ExportSyncStateJSON: %v", err)
	}
	if !strings.Contains(exported, `"seq_id":1234`) || !strings.Contains(exported, `"own_ig_id":"1"`) {
		t.Errorf("exported = %s, want seq_id=1234 and own_ig_id=1", exported)
	}
}

func TestValidationBeforeNetwork(t *testing.T) {
	client, err := New(fakeCookies)
	if err != nil {
		t.Fatalf("New: %v", err)
	}
	defer client.Close()

	if _, err := client.ThreadJSON("", 20, "", 1); err == nil || !strings.Contains(err.Error(), "thread ID is required") {
		t.Errorf("thread error = %v", err)
	}
	if _, err := client.SendTextJSON("thread-id", " ", "", "", 1); err == nil || !strings.Contains(err.Error(), "text is required") {
		t.Errorf("send text error = %v", err)
	}
	if _, err := client.SendTextWithMentionsJSON("thread-id", "hi @maya", "", "", "not-json", 1); err == nil || !strings.Contains(err.Error(), "parse mentions") {
		t.Errorf("send text bad mentions error = %v", err)
	}
	if _, err := client.SendTextWithMentionsJSON("thread-id", "hi @maya", "", "", `[{"offset":0,"length":50,"type":"person","fbid":1}]`, 1); err == nil || !strings.Contains(err.Error(), "out of range") {
		t.Errorf("send text out of range mention error = %v", err)
	}
	if _, err := client.SendMediaJSON("123", "photo.png", "image/png", nil, "", "", 1); err == nil || !strings.Contains(err.Error(), "media file is empty") {
		t.Errorf("send media error = %v", err)
	}
	if _, err := client.SendNewDMJSON("", "hello", "", 1); err == nil || !strings.Contains(err.Error(), "recipient FBID is required") {
		t.Errorf("new DM empty recipient error = %v", err)
	}
	if _, err := client.SendNewDMJSON("abc", "hello", "", 1); err == nil || !strings.Contains(err.Error(), "must be numeric") {
		t.Errorf("new DM non-numeric recipient error = %v", err)
	}
	if _, err := client.SendNewDMJSON("123", " ", "", 1); err == nil || !strings.Contains(err.Error(), "text is required") {
		t.Errorf("new DM text error = %v", err)
	}
	if _, err := client.SearchUsersJSON("  ", 1); err == nil || !strings.Contains(err.Error(), "search query is required") {
		t.Errorf("search error = %v", err)
	}
	if _, err := client.ProfileJSON("  ", 1); err == nil || !strings.Contains(err.Error(), "profile IG ID is required") {
		t.Errorf("profile error = %v", err)
	}
	if _, err := client.BlockUserJSON("  ", true, 1); err == nil || !strings.Contains(err.Error(), "target IG ID is required") {
		t.Errorf("block error = %v", err)
	}
	if _, err := client.EditJSON("thread-id", "message-id", " ", "", 1); err == nil || !strings.Contains(err.Error(), "text is required") {
		t.Errorf("edit error = %v", err)
	}
	if _, err := client.UnsendJSON("thread-id", "", 1); err == nil || !strings.Contains(err.Error(), "message ID is required") {
		t.Errorf("unsend error = %v", err)
	}
	if _, err := client.MuteJSON("thread-id", -2, 1); err == nil || !strings.Contains(err.Error(), "mute seconds") {
		t.Errorf("mute error = %v", err)
	}
	if _, err := client.PinJSON("", true, 1); err == nil || !strings.Contains(err.Error(), "thread ID is required") {
		t.Errorf("pin error = %v", err)
	}
	if _, err := client.ReactJSON("thread-id", "message-id", "", false, 1); err == nil || !strings.Contains(err.Error(), "emoji is required") {
		t.Errorf("react error = %v", err)
	}
	if _, err := client.MarkReadJSON("", "", "", 0, 1); err == nil || !strings.Contains(err.Error(), "thread ID is required") {
		t.Errorf("mark read error = %v", err)
	}
	if _, err := client.DownloadMediaJSON("thread-id", "", 0, "/tmp/out.png", 1); err == nil || !strings.Contains(err.Error(), "message ID is required") {
		t.Errorf("download error = %v", err)
	}
	if _, err := client.AddMembersJSON("thread-id", "not-json", 1); err == nil || !strings.Contains(err.Error(), "parse user IG IDs") {
		t.Errorf("add members bad json error = %v", err)
	}
	if _, err := client.AddMembersJSON("thread-id", "[]", 1); err == nil || !strings.Contains(err.Error(), "user IG ID") {
		t.Errorf("add members empty error = %v", err)
	}
	if _, err := client.RemoveMemberJSON("thread-id", "", 1); err == nil || !strings.Contains(err.Error(), "user IG ID is required") {
		t.Errorf("remove member error = %v", err)
	}
	if _, err := client.LeaveGroupJSON("", 1); err == nil || !strings.Contains(err.Error(), "thread ID is required") {
		t.Errorf("leave group error = %v", err)
	}
	if _, err := client.DeleteThreadJSON("", false, 1); err == nil || !strings.Contains(err.Error(), "thread ID is required") {
		t.Errorf("delete thread error = %v", err)
	}
	if _, err := client.FolderPageJSON("invalid", "", 20, 1); err == nil || !strings.Contains(err.Error(), "unsupported folder") {
		t.Errorf("folder page error = %v", err)
	}
	if _, err := client.AcceptMessageRequestJSON("", 1); err == nil || !strings.Contains(err.Error(), "thread ID is required") {
		t.Errorf("accept message request error = %v", err)
	}
	if _, err := client.CreateGroupJSON("not-json", "", "", 1); err == nil || !strings.Contains(err.Error(), "parse recipient FBIDs") {
		t.Errorf("create group bad json error = %v", err)
	}
	if _, err := client.CreateGroupJSON("[]", "", "", 1); err == nil || !strings.Contains(err.Error(), "at least 2 recipients") {
		t.Errorf("create group empty error = %v", err)
	}
	if _, err := client.CreateGroupJSON(`["2001"]`, "", "", 1); err == nil || !strings.Contains(err.Error(), "at least 2 recipients") {
		t.Errorf("create group one recipient error = %v", err)
	}
	if _, err := client.EditGroupTitleJSON("", "Design crew", 1); err == nil || !strings.Contains(err.Error(), "thread ID is required") {
		t.Errorf("edit title thread error = %v", err)
	}
	if _, err := client.EditGroupTitleJSON("group-1", " ", 1); err == nil || !strings.Contains(err.Error(), "title is required") {
		t.Errorf("edit title empty error = %v", err)
	}
	if _, err := client.EditGroupAvatarJSON("", []byte{0xFF}, 1); err == nil || !strings.Contains(err.Error(), "thread ID is required") {
		t.Errorf("edit avatar thread error = %v", err)
	}
	if _, err := client.EditGroupAvatarJSON("group-1", nil, 1); err == nil || !strings.Contains(err.Error(), "avatar image is empty") {
		t.Errorf("edit avatar empty error = %v", err)
	}
	if _, err := client.RemoveGroupAvatarJSON(" ", 1); err == nil || !strings.Contains(err.Error(), "thread ID is required") {
		t.Errorf("remove avatar error = %v", err)
	}
	if _, err := client.AddAdminsJSON("group-1", "not-json", 1); err == nil || !strings.Contains(err.Error(), "parse user IG IDs") {
		t.Errorf("add admins bad json error = %v", err)
	}
	if _, err := client.AddAdminsJSON("group-1", "[]", 1); err == nil || !strings.Contains(err.Error(), "user IG ID") {
		t.Errorf("add admins empty error = %v", err)
	}
	if _, err := client.RemoveAdminsJSON("group-1", "[]", 1); err == nil || !strings.Contains(err.Error(), "user IG ID") {
		t.Errorf("remove admins empty error = %v", err)
	}
	if _, err := client.RemoveAdminsJSON("", `["2001"]`, 1); err == nil || !strings.Contains(err.Error(), "thread ID is required") {
		t.Errorf("remove admins thread error = %v", err)
	}
	if _, err := client.ChatThemesJSON("  ", 1); err == nil || !strings.Contains(err.Error(), "thread ID is required") {
		t.Errorf("chat themes thread error = %v", err)
	}
	if _, err := client.SetChatThemeJSON("", "theme-id", 1); err == nil || !strings.Contains(err.Error(), "thread IGID is required") {
		t.Errorf("set chat theme thread error = %v", err)
	}
	if _, err := client.SetChatThemeJSON("123", "  ", 1); err == nil || !strings.Contains(err.Error(), "theme ID is required") {
		t.Errorf("set chat theme id error = %v", err)
	}
	if _, err := client.ClearChatThemeJSON(" ", 1); err == nil || !strings.Contains(err.Error(), "thread IGID is required") {
		t.Errorf("clear chat theme thread error = %v", err)
	}
}

func TestNilClient(t *testing.T) {
	var client *Client
	if _, err := client.MailboxJSON(20, 1); err == nil || !strings.Contains(err.Error(), "client is not initialized") {
		t.Errorf("error = %v", err)
	}
}
