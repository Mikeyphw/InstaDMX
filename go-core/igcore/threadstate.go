package igcore

import (
	"context"
	"errors"
	"strconv"
	"strings"

	"go.mau.fi/mautrix-meta/pkg/instameow/slidetypes"
	"go.mau.fi/mautrix-meta/pkg/messagix/methods"
)

type MuteResult struct {
	ProtocolVersion    string `json:"protocol_version"`
	ThreadID           string `json:"thread_id"`
	MuteSeconds        int    `json:"mute_seconds"`
	IsMuted            bool   `json:"is_muted"`
	MuteUntilMS        int64  `json:"mute_until_ms,omitempty"`
	ResponseThreadID   string `json:"response_thread_id,omitempty"`
	OfflineThreadingID string `json:"offline_threading_id"`
}

type PinResult struct {
	ProtocolVersion  string `json:"protocol_version"`
	ThreadID         string `json:"thread_id"`
	Pinned           bool   `json:"pinned"`
	ResponseThreadID string `json:"response_thread_id,omitempty"`
}

type DeleteThreadResult struct {
	ProtocolVersion  string `json:"protocol_version"`
	ThreadID         string `json:"thread_id"`
	MarkAsSpam       bool   `json:"mark_as_spam,omitempty"`
	ResponseThreadID string `json:"response_thread_id,omitempty"`
}

type AcceptMessageRequestResult struct {
	ProtocolVersion    string `json:"protocol_version"`
	ThreadID           string `json:"thread_id"`
	Folder             string `json:"folder,omitempty"`
	SystemFolder       string `json:"system_folder,omitempty"`
	ResponseThreadID   string `json:"response_thread_id,omitempty"`
	OfflineThreadingID string `json:"offline_threading_id"`
}

// SetMuted mutes a thread for muteSeconds seconds. -1 means forever and 0
// unmutes.
func (c *Client) SetMuted(ctx context.Context, threadID string, muteSeconds int) (*MuteResult, error) {
	if c == nil || c.inner == nil {
		return nil, errors.New("client is not initialized")
	}
	threadID = strings.TrimSpace(threadID)
	if threadID == "" {
		return nil, errors.New("thread ID is required")
	}
	if muteSeconds < -1 {
		return nil, errors.New("mute seconds must be -1, 0, or a positive number")
	}
	otid := strconv.FormatInt(methods.GenerateEpochID(), 10)
	if _, err := c.bootstrap(ctx); err != nil {
		return nil, err
	}

	c.rpcMu.Lock()
	response, err := c.inner.MuteThread(ctx, buildMuteThreadRequest(threadID, muteSeconds, otid))
	c.rpcMu.Unlock()
	if err != nil {
		return nil, err
	}
	if response == nil {
		return nil, errors.New("Instagram returned an empty mute response")
	}

	return newMuteResult(threadID, muteSeconds, otid, response), nil
}

func newMuteResult(threadID string, muteSeconds int, otid string, response *slidetypes.MuteThreadResponse) *MuteResult {
	result := &MuteResult{
		ProtocolVersion:    ProtocolVersion,
		ThreadID:           threadID,
		MuteSeconds:        muteSeconds,
		IsMuted:            response.Data.IsMuted,
		ResponseThreadID:   response.Data.ThreadID,
		OfflineThreadingID: otid,
	}
	if response.Data.MuteUntil != nil {
		result.MuteUntilMS = *response.Data.MuteUntil
		if result.MuteUntilMS != 0 {
			result.IsMuted = true
		}
	}
	return result
}

// SetPinned pins or unpins a thread.
func (c *Client) SetPinned(ctx context.Context, threadID string, pin bool) (*PinResult, error) {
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
	response, err := c.inner.PinThread(ctx, buildPinThreadRequest(threadID, pin))
	c.rpcMu.Unlock()
	if err != nil {
		return nil, err
	}
	if response == nil {
		return nil, errors.New("Instagram returned an empty pin response")
	}

	return &PinResult{
		ProtocolVersion:  ProtocolVersion,
		ThreadID:         threadID,
		Pinned:           response.Data.IsPin,
		ResponseThreadID: response.Data.ThreadID,
	}, nil
}

func buildMuteThreadRequest(threadID string, muteSeconds int, otid string) *slidetypes.MuteThreadRequest {
	return &slidetypes.MuteThreadRequest{
		ThreadID:           threadID,
		MuteSeconds:        muteSeconds,
		OfflineThreadingID: otid,
	}
}

func buildPinThreadRequest(threadID string, pin bool) *slidetypes.PinThreadRequest {
	return &slidetypes.PinThreadRequest{
		ThreadID: threadID,
		Pin:      pin,
	}
}

// DeleteThread hides a thread from the viewer's inbox. When markAsSpam is true,
// Instagram also routes future message requests from the sender to spam.
func (c *Client) DeleteThread(ctx context.Context, threadID string, markAsSpam bool) (*DeleteThreadResult, error) {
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
	response, err := c.inner.DeleteThread(ctx, buildDeleteThreadRequest(threadID, markAsSpam))
	c.rpcMu.Unlock()
	if err != nil {
		return nil, err
	}
	if response == nil {
		return nil, errors.New("Instagram returned an empty delete thread response")
	}

	return newDeleteThreadResult(threadID, markAsSpam, response), nil
}

func buildDeleteThreadRequest(threadID string, markAsSpam bool) *slidetypes.DeleteThreadRequest {
	return &slidetypes.DeleteThreadRequest{
		ThreadID:   threadID,
		MarkAsSpam: markAsSpam,
	}
}

func newDeleteThreadResult(threadID string, markAsSpam bool, response *slidetypes.DeleteThreadResponse) *DeleteThreadResult {
	result := &DeleteThreadResult{
		ProtocolVersion: ProtocolVersion,
		ThreadID:        threadID,
		MarkAsSpam:      markAsSpam,
	}
	if response != nil {
		result.ResponseThreadID = response.HideThread.ID
	}
	return result
}

// AcceptMessageRequest moves a pending or spam message request into the main inbox.
func (c *Client) AcceptMessageRequest(ctx context.Context, threadID string) (*AcceptMessageRequestResult, error) {
	if c == nil || c.inner == nil {
		return nil, errors.New("client is not initialized")
	}
	threadID = strings.TrimSpace(threadID)
	if threadID == "" {
		return nil, errors.New("thread ID is required")
	}
	otid := strconv.FormatInt(methods.GenerateEpochID(), 10)
	if _, err := c.bootstrap(ctx); err != nil {
		return nil, err
	}

	c.rpcMu.Lock()
	response, err := c.inner.AcceptMessageRequest(ctx, buildAcceptMessageRequestRequest(threadID, otid))
	c.rpcMu.Unlock()
	if err != nil {
		return nil, err
	}
	if response == nil {
		return nil, errors.New("Instagram returned an empty accept message request response")
	}

	return newAcceptMessageRequestResult(threadID, otid, response), nil
}

func buildAcceptMessageRequestRequest(threadID, otid string) *slidetypes.AcceptMessageRequestRequest {
	return &slidetypes.AcceptMessageRequestRequest{
		ThreadID:           threadID,
		IGInboxFolder:      nil,
		OfflineThreadingID: otid,
	}
}

func newAcceptMessageRequestResult(threadID, otid string, response *slidetypes.AcceptMessageRequestResponse) *AcceptMessageRequestResult {
	result := &AcceptMessageRequestResult{
		ProtocolVersion:    ProtocolVersion,
		ThreadID:           threadID,
		SystemFolder:       FolderInbox,
		OfflineThreadingID: otid,
	}
	if response != nil {
		result.Folder = strings.TrimSpace(response.Data.Folder)
		if sf := strings.TrimSpace(response.Data.SystemFolder); sf != "" {
			result.SystemFolder = sf
		}
		result.ResponseThreadID = response.Data.ThreadID
	}
	return result
}
