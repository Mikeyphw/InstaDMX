package igcore

import (
	"context"
	"errors"
	"strings"
)

// BlockResult is the normalized result of blocking or unblocking an account.
type BlockResult struct {
	ProtocolVersion string `json:"protocol_version"`
	IGID            string `json:"ig_id"`
	Blocked         bool   `json:"blocked"`
}

// SetUserBlocked blocks or unblocks the account identified by its Instagram
// profile ID through the pinned web GraphQL mutations.
func (c *Client) SetUserBlocked(ctx context.Context, igid string, blocked bool) (*BlockResult, error) {
	if c == nil || c.inner == nil {
		return nil, errors.New("client is not initialized")
	}

	igid = strings.TrimSpace(igid)
	if igid == "" {
		return nil, errors.New("target IG ID is required")
	}

	if _, err := c.bootstrap(ctx); err != nil {
		return nil, err
	}

	c.rpcMu.Lock()
	err := c.inner.SetUserBlocked(ctx, igid, blocked)
	c.rpcMu.Unlock()
	if err != nil {
		return nil, err
	}

	return &BlockResult{
		ProtocolVersion: ProtocolVersion,
		IGID:            igid,
		Blocked:         blocked,
	}, nil
}
