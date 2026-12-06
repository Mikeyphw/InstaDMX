package igcore

import (
	"context"
	"errors"
	"fmt"
	"strconv"
	"strings"

	"go.mau.fi/mautrix-meta/pkg/instameow/slidetypes"
	"go.mau.fi/mautrix-meta/pkg/messagix/methods"
)

const (
	// MinGroupRecipients and MaxGroupRecipients bound the participant list the
	// create mutation accepts. The pinned library has no constants for these;
	// Instagram rejects lists outside this range server-side.
	MinGroupRecipients = 2
	MaxGroupRecipients = 250
)

type CreateGroupResult struct {
	ProtocolVersion    string            `json:"protocol_version"`
	ThreadID           string            `json:"thread_id"`
	ThreadFBID         string            `json:"thread_fbid,omitempty"`
	ThreadTitle        string            `json:"thread_title,omitempty"`
	RecipientFBIDs     []string          `json:"recipient_fbids"`
	OfflineThreadingID string            `json:"offline_threading_id"`
	Folder             string            `json:"folder,omitempty"`
	Participants       []ParticipantView `json:"participants,omitempty"`
	// TitleApplied is set when the optional follow-up rename succeeded.
	TitleApplied bool `json:"title_applied,omitempty"`
	// TitleError reports a rename that failed after the group already existed,
	// so callers keep the new thread instead of retrying the creation.
	TitleError string `json:"title_error,omitempty"`
}

type EditGroupTitleResult struct {
	ProtocolVersion string `json:"protocol_version"`
	ThreadID        string `json:"thread_id"`
	Title           string `json:"title"`
}

type EditGroupAvatarResult struct {
	ProtocolVersion string `json:"protocol_version"`
	ThreadID        string `json:"thread_id"`
}

type RemoveGroupAvatarResult struct {
	ProtocolVersion string `json:"protocol_version"`
	ThreadID        string `json:"thread_id"`
}

type AddAdminsResult struct {
	ProtocolVersion  string   `json:"protocol_version"`
	ThreadID         string   `json:"thread_id"`
	AddedUserIGIDs   []string `json:"added_user_ig_ids"`
	AdminUserIDs     []string `json:"admin_user_ids,omitempty"`
	ResponseThreadID string   `json:"response_thread_id,omitempty"`
}

type RemoveAdminsResult struct {
	ProtocolVersion  string   `json:"protocol_version"`
	ThreadID         string   `json:"thread_id"`
	RemovedUserIGIDs []string `json:"removed_user_ig_ids"`
	AdminUserIDs     []string `json:"admin_user_ids,omitempty"`
	ResponseThreadID string   `json:"response_thread_id,omitempty"`
}

// CreateGroup creates a group thread with the given recipient FBIDs. Instagram
// has no title field on the create mutation, so a non-empty title is applied
// with a follow-up EditGroupTitle. The new thread is resolved from the inbox
// after creation; Instagram may lag behind the create response, in which case
// ThreadID stays on the FBID from that response.
func (c *Client) CreateGroup(ctx context.Context, recipientFBIDs []string, title, otid string) (*CreateGroupResult, error) {
	if c == nil || c.inner == nil {
		return nil, errors.New("client is not initialized")
	}

	request, cleanedIDs, err := buildCreateGroupRequest(recipientFBIDs, otid)
	if err != nil {
		return nil, err
	}
	title = strings.TrimSpace(title)
	if _, err := c.bootstrap(ctx); err != nil {
		return nil, err
	}

	c.rpcMu.Lock()
	response, err := c.inner.CreateGroup(ctx, request)
	c.rpcMu.Unlock()
	if err != nil {
		return nil, err
	}
	if response == nil {
		return nil, errors.New("Instagram returned an empty create group response")
	}

	result := newCreateGroupResult(request, cleanedIDs, response)
	if mailbox, err := c.LoadMailbox(ctx, 0); err == nil {
		if thread, ok := findCreatedGroupThread(mailbox, result.ThreadFBID); ok {
			applyCreatedGroupThread(result, thread)
		}
	}
	if title != "" {
		titleThreadID := result.ThreadFBID
		if titleThreadID == "" {
			titleThreadID = result.ThreadID
		}
		if _, err := c.EditGroupTitle(ctx, titleThreadID, title); err != nil {
			result.TitleError = err.Error()
		} else {
			result.TitleApplied = true
			result.ThreadTitle = title
		}
	}
	return result, nil
}

// EditGroupTitle renames a group thread. Only groups can be renamed.
func (c *Client) EditGroupTitle(ctx context.Context, threadID, title string) (*EditGroupTitleResult, error) {
	if c == nil || c.inner == nil {
		return nil, errors.New("client is not initialized")
	}
	threadID, title, err := normalizeGroupTitle(threadID, title)
	if err != nil {
		return nil, err
	}
	if _, err := c.bootstrap(ctx); err != nil {
		return nil, err
	}

	c.rpcMu.Lock()
	err = c.inner.EditGroupTitle(ctx, threadID, title)
	c.rpcMu.Unlock()
	if err != nil {
		return nil, err
	}
	return &EditGroupTitleResult{
		ProtocolVersion: ProtocolVersion,
		ThreadID:        threadID,
		Title:           title,
	}, nil
}

// EditGroupAvatar uploads and applies a group photo. The bytes may be JPEG or
// PNG; the pinned client re-encodes other image formats as JPEG.
func (c *Client) EditGroupAvatar(ctx context.Context, threadID string, avatar []byte) (*EditGroupAvatarResult, error) {
	if c == nil || c.inner == nil {
		return nil, errors.New("client is not initialized")
	}
	threadID, avatar, err := normalizeGroupAvatar(threadID, avatar)
	if err != nil {
		return nil, err
	}
	if _, err := c.bootstrap(ctx); err != nil {
		return nil, err
	}

	c.rpcMu.Lock()
	err = c.inner.EditGroupAvatar(ctx, threadID, avatar)
	c.rpcMu.Unlock()
	if err != nil {
		return nil, err
	}
	return &EditGroupAvatarResult{
		ProtocolVersion: ProtocolVersion,
		ThreadID:        threadID,
	}, nil
}

// RemoveGroupAvatar clears the group's custom photo.
func (c *Client) RemoveGroupAvatar(ctx context.Context, threadID string) (*RemoveGroupAvatarResult, error) {
	if c == nil || c.inner == nil {
		return nil, errors.New("client is not initialized")
	}
	threadID = strings.TrimSpace(threadID)
	if threadID == "" {
		return nil, errors.New("thread ID is required")
	}
	if _, err := c.bootstrap(ctx); err != nil {
		return nil, err
	}

	c.rpcMu.Lock()
	err := c.inner.RemoveGroupAvatar(ctx, threadID)
	c.rpcMu.Unlock()
	if err != nil {
		return nil, err
	}
	return &RemoveGroupAvatarResult{
		ProtocolVersion: ProtocolVersion,
		ThreadID:        threadID,
	}, nil
}

// AddAdmins grants group admin permissions to one or more accounts by IG user
// ID. The viewer must already be a group admin.
func (c *Client) AddAdmins(ctx context.Context, threadID string, userIGIDs []string) (*AddAdminsResult, error) {
	if c == nil || c.inner == nil {
		return nil, errors.New("client is not initialized")
	}
	request, cleanedIDs, err := buildModifyAdminsRequest(threadID, userIGIDs)
	if err != nil {
		return nil, err
	}
	if _, err := c.bootstrap(ctx); err != nil {
		return nil, err
	}

	c.rpcMu.Lock()
	response, err := c.inner.AddAdmins(ctx, request)
	c.rpcMu.Unlock()
	if err != nil {
		return nil, err
	}
	if response == nil {
		return nil, errors.New("Instagram returned an empty add admins response")
	}
	return newAddAdminsResult(request.ThreadID, cleanedIDs, response), nil
}

// RemoveAdmins revokes group admin permissions from one or more accounts by IG
// user ID. The viewer must already be a group admin.
func (c *Client) RemoveAdmins(ctx context.Context, threadID string, userIGIDs []string) (*RemoveAdminsResult, error) {
	if c == nil || c.inner == nil {
		return nil, errors.New("client is not initialized")
	}
	request, cleanedIDs, err := buildModifyAdminsRequest(threadID, userIGIDs)
	if err != nil {
		return nil, err
	}
	if _, err := c.bootstrap(ctx); err != nil {
		return nil, err
	}

	c.rpcMu.Lock()
	response, err := c.inner.RemoveAdmins(ctx, request)
	c.rpcMu.Unlock()
	if err != nil {
		return nil, err
	}
	if response == nil {
		return nil, errors.New("Instagram returned an empty remove admins response")
	}
	return newRemoveAdminsResult(request.ThreadID, cleanedIDs, response), nil
}

func buildCreateGroupRequest(recipientFBIDs []string, otid string) (*slidetypes.CreateGroupRequest, []string, error) {
	cleaned := normalizeStringIDs(recipientFBIDs)
	if len(cleaned) < MinGroupRecipients {
		return nil, nil, fmt.Errorf("at least %d recipients are required", MinGroupRecipients)
	}
	if len(cleaned) > MaxGroupRecipients {
		return nil, nil, fmt.Errorf("group has %d recipients; the maximum is %d", len(cleaned), MaxGroupRecipients)
	}
	for _, fbid := range cleaned {
		if _, err := strconv.ParseInt(fbid, 10, 64); err != nil {
			return nil, nil, fmt.Errorf("recipient FBID %q must be numeric", fbid)
		}
	}
	if otid == "" {
		otid = strconv.FormatInt(methods.GenerateEpochID(), 10)
	}
	return &slidetypes.CreateGroupRequest{
		RecipientFBIDs:     cleaned,
		OfflineThreadingID: otid,
		// The pinned bridge omits entry_point, so the mutation sends null.
		EntryPoint: nil,
	}, cleaned, nil
}

func newCreateGroupResult(request *slidetypes.CreateGroupRequest, recipientFBIDs []string, response *slidetypes.CreateGroupResponse) *CreateGroupResult {
	result := &CreateGroupResult{
		ProtocolVersion:    ProtocolVersion,
		RecipientFBIDs:     recipientFBIDs,
		OfflineThreadingID: request.OfflineThreadingID,
	}
	if response != nil {
		result.ThreadFBID = strings.TrimSpace(response.Data.ID)
		result.ThreadID = result.ThreadFBID
		if response.Data.Thread != nil {
			result.Folder = response.Data.Thread.Folder
		}
	}
	return result
}

// findCreatedGroupThread locates the new group in the inbox. Instagram has
// historically returned the group's FBID as the thread key, so match on every
// ID form the mailbox exposes.
func findCreatedGroupThread(mailbox *MailboxView, threadFBID string) (ThreadView, bool) {
	threadFBID = strings.TrimSpace(threadFBID)
	if mailbox == nil || threadFBID == "" {
		return ThreadView{}, false
	}
	for _, thread := range mailbox.Threads {
		if thread.ThreadFBID == threadFBID || thread.ID == threadFBID ||
			(thread.ThreadKey != 0 && strconv.FormatInt(thread.ThreadKey, 10) == threadFBID) {
			return thread, true
		}
	}
	return ThreadView{}, false
}

func applyCreatedGroupThread(result *CreateGroupResult, thread ThreadView) {
	if thread.ID != "" {
		result.ThreadID = thread.ID
	}
	result.ThreadTitle = thread.Title
	result.Participants = thread.Participants
	if thread.Folder != "" {
		result.Folder = thread.Folder
	}
}

func normalizeGroupTitle(threadID, title string) (string, string, error) {
	threadID = strings.TrimSpace(threadID)
	title = strings.TrimSpace(title)
	if threadID == "" {
		return "", "", errors.New("thread ID is required")
	}
	if title == "" {
		return "", "", errors.New("title is required")
	}
	return threadID, title, nil
}

func normalizeGroupAvatar(threadID string, avatar []byte) (string, []byte, error) {
	threadID = strings.TrimSpace(threadID)
	if threadID == "" {
		return "", nil, errors.New("thread ID is required")
	}
	if len(avatar) == 0 {
		return "", nil, errors.New("avatar image is empty")
	}
	return threadID, avatar, nil
}

func buildModifyAdminsRequest(threadID string, userIGIDs []string) (*slidetypes.ModifyAdminsRequest, []string, error) {
	threadID = strings.TrimSpace(threadID)
	if threadID == "" {
		return nil, nil, errors.New("thread ID is required")
	}
	cleaned := normalizeStringIDs(userIGIDs)
	if len(cleaned) == 0 {
		return nil, nil, errors.New("at least one user IG ID is required")
	}
	return &slidetypes.ModifyAdminsRequest{
		ThreadID:  threadID,
		UserIGIDs: cleaned,
	}, cleaned, nil
}

func newAddAdminsResult(threadID string, addedIDs []string, response *slidetypes.AddAdminsResponse) *AddAdminsResult {
	result := &AddAdminsResult{
		ProtocolVersion: ProtocolVersion,
		ThreadID:        threadID,
		AddedUserIGIDs:  addedIDs,
	}
	if response != nil {
		result.ResponseThreadID = response.Thread.ID
		result.AdminUserIDs = normalizeStringIDs(response.Thread.AdminUserIDs)
	}
	return result
}

func newRemoveAdminsResult(threadID string, removedIDs []string, response *slidetypes.RemoveAdminsResponse) *RemoveAdminsResult {
	result := &RemoveAdminsResult{
		ProtocolVersion:  ProtocolVersion,
		ThreadID:         threadID,
		RemovedUserIGIDs: removedIDs,
	}
	if response != nil {
		result.ResponseThreadID = response.Thread.ID
		result.AdminUserIDs = normalizeStringIDs(response.Thread.AdminUserIDs)
	}
	return result
}
