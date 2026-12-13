package igcore

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"strings"
	"time"

	"go.mau.fi/mautrix-meta/pkg/instameow"
	"go.mau.fi/mautrix-meta/pkg/messagix/cookies"
)

const (
	syncStateVersion = 1

	// If a restored DumpState fails to connect this many times in a row before
	// ever subscribing, bail out of instameow.Connect so Watch refreshes the
	// inbox configs instead of retrying stale tokens indefinitely.
	cachedStateMaxConnectFailures = 2
)

// SyncState holds the persisted realtime cursor and instameow's dumped
// reconnection configs. ReconnectionState contains bootstrap tokens and must
// only be written to encrypted or 0600 storage, never logged or emitted in
// Event JSON.
type SyncState struct {
	Version           int             `json:"version"`
	SeqID             int64           `json:"seq_id,omitempty"`
	SeqIDTSMS         int64           `json:"seq_id_ts_ms,omitempty"`
	OwnFBID           int64           `json:"own_fbid,omitempty"`
	OwnIGID           string          `json:"own_ig_id,omitempty"`
	ReconnectionState json.RawMessage `json:"reconnection_state,omitempty"`
}

// ExportSyncState serializes the current seq_id and cached reconnection state
// for encrypted persistence across restarts.
func (c *Client) ExportSyncState() ([]byte, error) {
	if c == nil || c.inner == nil {
		return nil, errors.New("client is not initialized")
	}

	c.mu.Lock()
	state := SyncState{
		Version: syncStateVersion,
		SeqID:   c.seqID,
		OwnFBID: c.ownFBID,
		OwnIGID: c.ownIGID,
	}
	if !c.seqIDTS.IsZero() {
		state.SeqIDTSMS = c.seqIDTS.UnixMilli()
	}
	if len(c.reconnectionState) > 0 {
		state.ReconnectionState = cloneBytes(c.reconnectionState)
	}
	c.mu.Unlock()

	if state.SeqID <= 0 && len(state.ReconnectionState) == 0 {
		return nil, errors.New("no sync state available")
	}
	return json.Marshal(state)
}

// LoadSyncState restores a previously exported sync state before Watch starts.
// If the cached reconnection configs expired (>24h) but seq_id is still valid,
// LoadSyncState keeps seq_id and returns nil so Watch reloads only the inbox
// configs without overwriting the cursor.
func (c *Client) LoadSyncState(data []byte) error {
	if c == nil || c.inner == nil {
		return errors.New("client is not initialized")
	}

	var state SyncState
	if err := json.Unmarshal(data, &state); err != nil {
		return fmt.Errorf("parse sync state: %w", err)
	}
	if state.Version != syncStateVersion {
		return fmt.Errorf("unsupported sync state version %d", state.Version)
	}
	if state.SeqID <= 0 && len(bytes.TrimSpace(state.ReconnectionState)) == 0 {
		return errors.New("sync state is empty")
	}

	ownIGID := strings.TrimSpace(state.OwnIGID)
	if ownIGID != "" {
		if cs := c.inner.GetCookies(); cs != nil {
			if cookieUserID := strings.TrimSpace(cs.Get(cookies.IGCookieDSUserID)); cookieUserID != "" && cookieUserID != ownIGID {
				return errors.New("sync state belongs to a different account")
			}
		}
	}

	c.rpcMu.Lock()
	defer c.rpcMu.Unlock()

	var seqTS time.Time
	if state.SeqID > 0 {
		if state.SeqIDTSMS > 0 {
			seqTS = time.UnixMilli(state.SeqIDTSMS)
		} else {
			seqTS = time.Now()
		}
		c.inner.SetSeqID(state.SeqID, seqTS)
	}

	var loadedConfigs bool
	var configErr error
	trimmedReconn := bytes.TrimSpace(state.ReconnectionState)
	if len(trimmedReconn) > 0 {
		if !reconnectionStateHasConfigs(trimmedReconn) {
			configErr = errors.New("cached reconnection state has empty configs")
		} else if err := c.inner.LoadState(trimmedReconn); err != nil {
			configErr = err
		} else if !c.inner.IsAuthenticated() {
			configErr = errors.New("cached reconnection state is not authenticated")
		} else {
			loadedConfigs = true
		}
	}

	if !loadedConfigs && state.SeqID <= 0 {
		if configErr != nil {
			return configErr
		}
		return errors.New("sync state has no usable seq_id or configs")
	}

	c.mu.Lock()
	if state.SeqID > 0 {
		c.seqID = state.SeqID
		c.seqIDTS = seqTS
	}
	if state.OwnFBID != 0 {
		c.ownFBID = state.OwnFBID
	}
	if ownIGID != "" {
		c.ownIGID = ownIGID
	}
	if loadedConfigs {
		if fbid := c.inner.GetOwnFBID(); fbid != 0 {
			c.ownFBID = fbid
		}
		c.reconnectionState = cloneBytes(trimmedReconn)
		c.bootstrapped = true
		c.loadedFromCache = true
	} else {
		c.reconnectionState = nil
		c.bootstrapped = false
		c.loadedFromCache = false
	}
	c.mu.Unlock()

	if !loadedConfigs && configErr != nil && !errors.Is(configErr, instameow.ErrCachedStateTooOld) {
		c.log.Debug().Err(configErr).Msg("Ignoring stale reconnection configs; keeping saved seq_id")
	}
	return nil
}

// bootstrapForWatch prepares the client for Connect. When LoadSyncState loaded
// fresh configs and a seq_id, it skips HTTP bootstrap completely. When seq_id
// is set without fresh configs, it calls ReloadIndex so the saved cursor is
// preserved for delta replay.
func (c *Client) bootstrapForWatch(ctx context.Context) error {
	c.mu.Lock()
	ready := c.bootstrapped
	c.mu.Unlock()
	if ready && c.inner.HasSeqID() {
		return nil
	}

	if c.inner.HasSeqID() {
		c.rpcMu.Lock()
		_, err := c.inner.ReloadIndex(ctx)
		authenticated := err == nil && c.inner.IsAuthenticated()
		var ownFBID int64
		if authenticated {
			ownFBID = c.inner.GetOwnFBID()
		}
		c.rpcMu.Unlock()
		if err != nil {
			return err
		}
		if authenticated {
			c.mu.Lock()
			if ownFBID != 0 {
				c.ownFBID = ownFBID
			}
			c.bootstrapped = true
			c.loadedFromCache = false
			c.mu.Unlock()
			return nil
		}
	}

	_, err := c.bootstrap(ctx)
	return err
}

func (c *Client) recordSeqID(seqID int64, ts time.Time) {
	if seqID <= 0 {
		return
	}
	if ts.IsZero() {
		ts = time.Now()
	}
	c.mu.Lock()
	c.seqID = seqID
	c.seqIDTS = ts
	c.mu.Unlock()
}

func (c *Client) emitSyncStateEvent() {
	if c.onEvent == nil {
		return
	}
	c.mu.Lock()
	seqID := c.seqID
	var tsMS int64
	if !c.seqIDTS.IsZero() {
		tsMS = c.seqIDTS.UnixMilli()
	}
	c.mu.Unlock()
	c.onEvent(Event{
		Type:        "sync.state",
		SeqID:       seqID,
		TimestampMS: tsMS,
	})
}

func reconnectionStateHasConfigs(raw []byte) bool {
	var envelope struct {
		Configs json.RawMessage `json:"Configs"`
	}
	if err := json.Unmarshal(raw, &envelope); err != nil {
		return false
	}
	trimmed := bytes.TrimSpace(envelope.Configs)
	return len(trimmed) > 0 && !bytes.Equal(trimmed, []byte("null"))
}

func cloneBytes(in []byte) []byte {
	if len(in) == 0 {
		return nil
	}
	out := make([]byte, len(in))
	copy(out, in)
	return out
}
