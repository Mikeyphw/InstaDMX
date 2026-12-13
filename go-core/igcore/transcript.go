package igcore

import (
	"context"
	"errors"
	"strings"

	"go.mau.fi/mautrix-meta/pkg/messagix/graphql"
)

// Web GraphQL doc for voice-message transcription. mautrix-meta has no
// transcription support, so this is registered into upstream's exported doc
// map, mirroring the notes operations. The doc ID is web-pinned and rotates;
// recapture from the web client and update here if requests start failing.
//
// Captured 2026-12-10 from the instagram.com web client: the transcription
// button passes the audio attachment's attachment_fbid as media_id, and the
// mutation returns the transcript text in edges[0].node.
const (
	transcriptionOperation = "IGDAudioTranscriptionButtonOffMsysMutation"
	transcriptionDocID     = "35263279109985185"
)

func init() {
	registerTranscriptionDoc()
}

// registerTranscriptionDoc adds the transcription operation to upstream's
// doc registry without overwriting an entry upstream already provides.
func registerTranscriptionDoc() {
	if _, exists := graphql.GraphQLDocs[transcriptionOperation]; !exists {
		graphql.GraphQLDocs[transcriptionOperation] = graphql.GraphQLDoc{
			DocID:        transcriptionDocID,
			FriendlyName: transcriptionOperation,
		}
	}
}

// TranscriptView is the text Instagram transcribed for one voice note.
type TranscriptView struct {
	ProtocolVersion string `json:"protocol_version"`
	AttachmentFBID  string `json:"attachment_fbid"`
	Text            string `json:"text"`
}

type transcribeAudioVariables struct {
	Input transcribeAudioInput `json:"input"`
}

type transcribeAudioInput struct {
	MediaID string `json:"media_id"`
}

type transcriptionData struct {
	Transcription *transcriptionConnection `json:"xig_media_message_transcription"`
}

type transcriptionConnection struct {
	Edges []transcriptionEdge `json:"edges"`
}

type transcriptionEdge struct {
	Node string `json:"node"`
}

// TranscribeAudio asks Instagram to transcribe one voice-note attachment.
// attachmentFBID is MediaView.AttachmentFBID for an audio media item (the
// attachments table's remote_fbid in the app). Instagram transcribes
// server-side and caches the result per attachment.
func (c *Client) TranscribeAudio(ctx context.Context, attachmentFBID string) (*TranscriptView, error) {
	if c == nil || c.inner == nil {
		return nil, errors.New("client is not initialized")
	}
	attachmentFBID = strings.TrimSpace(attachmentFBID)
	if attachmentFBID == "" {
		return nil, errors.New("audio attachment FBID is required")
	}
	if _, err := c.bootstrap(ctx); err != nil {
		return nil, err
	}

	variables := transcribeAudioVariables{Input: transcribeAudioInput{MediaID: attachmentFBID}}
	data, err := makeWebGraphQLRequest[*transcriptionData](ctx, c, transcriptionOperation, variables)
	if err != nil {
		return nil, err
	}

	text := ""
	if data != nil && data.Transcription != nil && len(data.Transcription.Edges) > 0 {
		text = strings.TrimSpace(data.Transcription.Edges[0].Node)
	}
	if text == "" {
		return nil, errors.New("Instagram returned an empty transcription")
	}
	return &TranscriptView{
		ProtocolVersion: ProtocolVersion,
		AttachmentFBID:  attachmentFBID,
		Text:            text,
	}, nil
}
