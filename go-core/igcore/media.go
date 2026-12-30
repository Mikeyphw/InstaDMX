package igcore

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"math"
	"mime"
	"net/http"
	"net/url"
	"os"
	"path"
	"path/filepath"
	"strconv"
	"strings"
	"time"

	"github.com/gabriel-vasile/mimetype"
	"go.mau.fi/mautrix-meta/pkg/instameow/slidetypes"
	"go.mau.fi/mautrix-meta/pkg/messagix/httpclient"
	"go.mau.fi/mautrix-meta/pkg/messagix/methods"
	"go.mau.fi/mautrix-meta/pkg/messagix/responses"
	"go.mau.fi/mautrix-meta/pkg/messagix/useragent"
)

const (
	MaxImageBytes = 8 * 1024 * 1024
	MaxMediaBytes = 25 * 1024 * 1024

	// MaxSharedMediaBytes bounds a shared reel download. Reels are usually
	// much larger than chat attachments; the app's media cache is 250 MiB.
	MaxSharedMediaBytes = 100 * 1024 * 1024

	// Bound metadata fetches so messagix's 5xx retry backoff (45s across 5
	// attempts) cannot stall rpcMu when Instagram returns 500 for an expired
	// or unavailable share.
	sharedStoryFetchTimeout = 5 * time.Second
	sharedMediaFetchTimeout = 10 * time.Second

	// VoiceWaveformSamplingFrequency is the sample rate Instagram expects for
	// voice clip waveforms. The app samples MediaRecorder amplitudes at the
	// same rate.
	VoiceWaveformSamplingFrequency = 9

	// maxVoiceWaveformSamples bounds the decoded waveform. At the sampling
	// frequency above this covers just over three minutes of audio.
	maxVoiceWaveformSamples = 2000
)

type MediaSendResult struct {
	ProtocolVersion    string `json:"protocol_version"`
	ThreadID           string `json:"thread_id"`
	OfflineThreadingID string `json:"offline_threading_id"`
	AttachmentFBID     string `json:"attachment_fbid"`
	Filename           string `json:"filename"`
	MimeType           string `json:"mime_type"`
	SizeBytes          int64  `json:"size_bytes"`
	Voice              bool   `json:"voice,omitempty"`
	Waveform           bool   `json:"waveform,omitempty"`
	IsForwarded        bool   `json:"is_forwarded,omitempty"`
	MessageID          string `json:"message_id,omitempty"`
	ID                 string `json:"id,omitempty"`
	TimestampMS        int64  `json:"timestamp_ms,omitempty"`
}

type mediaFile struct {
	Path      string
	Filename  string
	MimeType  string
	SizeBytes int64
	Data      []byte
	Voice     bool
	Waveform  []float64
}

// SendMedia uploads a local file through the web upload endpoint and sends the
// resulting attachment to an existing thread. threadID is the short IG chat ID.
func (c *Client) SendMedia(ctx context.Context, threadID, filePath, replyTo, otid string) (*MediaSendResult, error) {
	return c.SendMediaForwarded(ctx, threadID, filePath, replyTo, otid, nil)
}

// SendMediaForwarded uploads and sends a local file with optional forward metadata.
func (c *Client) SendMediaForwarded(ctx context.Context, threadID, filePath, replyTo, otid string, forward *ForwardInfo) (*MediaSendResult, error) {
	threadID, threadIDInt, err := parseMediaThreadID(c, threadID)
	if err != nil {
		return nil, err
	}
	file, err := readMediaFile(filePath)
	if err != nil {
		return nil, err
	}
	return c.sendMediaFile(ctx, threadID, threadIDInt, file, replyTo, otid, forward)
}

// SendMediaBytes is the in-memory variant of SendMedia for mobile callers that
// already have the file contents. Empty mimeType is detected from the data.
func (c *Client) SendMediaBytes(ctx context.Context, threadID, filename, mimeType string, data []byte, replyTo, otid string) (*MediaSendResult, error) {
	threadID, threadIDInt, err := parseMediaThreadID(c, threadID)
	if err != nil {
		return nil, err
	}
	file, err := newMediaData(filename, mimeType, data)
	if err != nil {
		return nil, err
	}
	return c.sendMediaFile(ctx, threadID, threadIDInt, file, replyTo, otid, nil)
}

// SendMediaFile uploads a local file by path with optional display filename and
// MIME type overrides, avoiding passing raw bytes across the JNI boundary.
func (c *Client) SendMediaFile(ctx context.Context, threadID, filePath, filename, mimeType, replyTo, otid string) (*MediaSendResult, error) {
	return c.SendMediaFileForwarded(ctx, threadID, filePath, filename, mimeType, replyTo, otid, nil)
}

// SendMediaFileForwarded uploads a local file by path with optional forward metadata.
func (c *Client) SendMediaFileForwarded(ctx context.Context, threadID, filePath, filename, mimeType, replyTo, otid string, forward *ForwardInfo) (*MediaSendResult, error) {
	threadID, threadIDInt, err := parseMediaThreadID(c, threadID)
	if err != nil {
		return nil, err
	}
	file, err := readMediaFileWithMetadata(filePath, filename, mimeType)
	if err != nil {
		return nil, err
	}
	return c.sendMediaFile(ctx, threadID, threadIDInt, file, replyTo, otid, forward)
}

func parseMediaThreadID(c *Client, threadID string) (string, int64, error) {
	if c == nil || c.inner == nil {
		return "", 0, errors.New("client is not initialized")
	}
	threadID = strings.TrimSpace(threadID)
	if threadID == "" {
		return "", 0, errors.New("thread ID is required")
	}
	threadIDInt, err := strconv.ParseInt(threadID, 10, 64)
	if err != nil {
		return "", 0, errors.New("thread ID must be numeric for media upload")
	}
	return threadID, threadIDInt, nil
}

// SendVoice uploads a local audio file as an Instagram voice note. The upload
// carries the voice_clip marker, so Instagram renders a playable voice bubble
// instead of a generic audio attachment.
func (c *Client) SendVoice(ctx context.Context, threadID, filePath, replyTo, otid string) (*MediaSendResult, error) {
	return c.SendVoiceForwarded(ctx, threadID, filePath, replyTo, otid, nil)
}

func (c *Client) SendVoiceForwarded(ctx context.Context, threadID, filePath, replyTo, otid string, forward *ForwardInfo) (*MediaSendResult, error) {
	threadID, threadIDInt, err := parseMediaThreadID(c, threadID)
	if err != nil {
		return nil, err
	}
	file, err := readMediaFile(filePath)
	if err != nil {
		return nil, err
	}
	// M4A files sometimes sniff as video/mp4 because they share the MP4
	// container. Trust an audio extension over content detection.
	if byExtension := mime.TypeByExtension(strings.ToLower(filepath.Ext(filePath))); strings.HasPrefix(byExtension, "audio/") {
		file.MimeType = strings.TrimSpace(strings.Split(byExtension, ";")[0])
	}
	if err := prepareVoiceFile(file); err != nil {
		return nil, err
	}
	return c.sendMediaFile(ctx, threadID, threadIDInt, file, replyTo, otid, forward)
}

// SendVoiceBytes is the in-memory variant of SendVoice for mobile callers.
// waveformJSON is an optional JSON array of amplitudes in the 0..1 range; an
// empty string lets Instagram render the note without a waveform.
func (c *Client) SendVoiceBytes(ctx context.Context, threadID, filename, mimeType string, data []byte, waveformJSON, replyTo, otid string) (*MediaSendResult, error) {
	threadID, threadIDInt, err := parseMediaThreadID(c, threadID)
	if err != nil {
		return nil, err
	}
	file, err := newMediaData(filename, mimeType, data)
	if err != nil {
		return nil, err
	}
	waveform, err := parseVoiceWaveform(waveformJSON)
	if err != nil {
		return nil, err
	}
	file.Waveform = waveform
	if err := prepareVoiceFile(file); err != nil {
		return nil, err
	}
	return c.sendMediaFile(ctx, threadID, threadIDInt, file, replyTo, otid, nil)
}

// SendVoiceFile uploads a local audio file by path as a voice note.
func (c *Client) SendVoiceFile(ctx context.Context, threadID, filePath, filename, mimeType, waveformJSON, replyTo, otid string) (*MediaSendResult, error) {
	return c.SendVoiceFileForwarded(ctx, threadID, filePath, filename, mimeType, waveformJSON, replyTo, otid, nil)
}

// SendVoiceFileForwarded uploads a local audio file by path as a voice note with optional forward metadata.
func (c *Client) SendVoiceFileForwarded(ctx context.Context, threadID, filePath, filename, mimeType, waveformJSON, replyTo, otid string, forward *ForwardInfo) (*MediaSendResult, error) {
	threadID, threadIDInt, err := parseMediaThreadID(c, threadID)
	if err != nil {
		return nil, err
	}
	file, err := readMediaFileWithMetadata(filePath, filename, mimeType)
	if err != nil {
		return nil, err
	}
	waveform, err := parseVoiceWaveform(waveformJSON)
	if err != nil {
		return nil, err
	}
	file.Waveform = waveform
	if err := prepareVoiceFile(file); err != nil {
		return nil, err
	}
	return c.sendMediaFile(ctx, threadID, threadIDInt, file, replyTo, otid, forward)
}

// prepareVoiceFile marks an audio attachment as a voice clip. The MIME check
// keeps callers from accidentally sending an image as a voice note.
func prepareVoiceFile(file *mediaFile) error {
	if file == nil {
		return errors.New("media file is required")
	}
	if !strings.HasPrefix(file.MimeType, "audio/") {
		return fmt.Errorf("voice notes must be audio; got %q", file.MimeType)
	}
	file.Voice = true
	return nil
}

// parseVoiceWaveform decodes the amplitude array produced by the recorder.
// Invalid or empty input is not fatal: the note is still sent, just without a
// waveform.
func parseVoiceWaveform(raw string) ([]float64, error) {
	raw = strings.TrimSpace(raw)
	if raw == "" {
		return nil, nil
	}
	var amplitudes []float64
	if err := json.Unmarshal([]byte(raw), &amplitudes); err != nil {
		return nil, fmt.Errorf("voice waveform must be a JSON array of numbers: %w", err)
	}
	if len(amplitudes) > maxVoiceWaveformSamples {
		amplitudes = amplitudes[:maxVoiceWaveformSamples]
	}
	for index, amplitude := range amplitudes {
		if math.IsNaN(amplitude) || amplitude < 0 {
			amplitudes[index] = 0
			continue
		}
		if amplitude > 1 {
			amplitudes[index] = 1
		}
	}
	return amplitudes, nil
}

func (c *Client) sendMediaFile(ctx context.Context, threadID string, threadIDInt int64, file *mediaFile, replyTo, otid string, forward *ForwardInfo) (*MediaSendResult, error) {
	if forward != nil && strings.TrimSpace(forward.SourceThreadID) == "" {
		return nil, errors.New("forwarded source thread ID is required")
	}
	if otid == "" {
		otid = strconv.FormatInt(methods.GenerateEpochID(), 10)
	}
	if _, err := c.bootstrap(ctx); err != nil {
		return nil, err
	}

	c.rpcMu.Lock()
	upload, err := c.inner.GetHTTP().SendMercuryUploadRequest(ctx, threadIDInt, newMercuryUpload(file))
	c.rpcMu.Unlock()
	if err != nil {
		return nil, err
	}
	if upload == nil || upload.Payload.RealMetadata == nil {
		return nil, errors.New("Instagram returned no upload metadata")
	}
	attachmentFBID := upload.Payload.RealMetadata.GetFbId()
	if attachmentFBID == 0 {
		return nil, errors.New("Instagram returned no attachment ID")
	}
	attachmentID := strconv.FormatInt(attachmentFBID, 10)

	request, err := buildSendMediaRequestWithForward(threadID, attachmentID, replyTo, otid, forward)
	if err != nil {
		return nil, err
	}

	c.rpcMu.Lock()
	response, err := c.inner.SendMedia(ctx, request)
	c.rpcMu.Unlock()
	if err != nil {
		return nil, err
	}
	if response == nil {
		return nil, errors.New("Instagram returned an empty media send response")
	}

	result := newMediaSendResult(threadID, otid, attachmentID, file, response.Message)
	result.IsForwarded = request.ForwardedFromThreadID != nil && *request.ForwardedFromThreadID != ""
	return result, nil
}

func buildSendMediaRequest(threadID, attachmentFBID, replyTo, otid string) *slidetypes.SendMediaRequest {
	request, _ := buildSendMediaRequestWithForward(threadID, attachmentFBID, replyTo, otid, nil)
	return request
}

func buildSendMediaRequestWithForward(threadID, attachmentFBID, replyTo, otid string, forward *ForwardInfo) (*slidetypes.SendMediaRequest, error) {
	request := &slidetypes.SendMediaRequest{
		AttachmentFBID:     attachmentFBID,
		ThreadID:           threadID,
		OfflineThreadingID: otid,
	}
	if replyTo = strings.TrimSpace(replyTo); replyTo != "" {
		request.ReplyToMessageID = &replyTo
	}
	if forward != nil {
		sourceID := strings.TrimSpace(forward.SourceThreadID)
		if sourceID == "" {
			return nil, errors.New("forwarded source thread ID is required")
		}
		fromOwn := forward.FromOwnMessage
		request.ForwardedFromThreadID = &sourceID
		request.IsForwardedFromOwnMessage = &fromOwn
	}
	return request, nil
}

func newMercuryUpload(file *mediaFile) *httpclient.MercuryUploadMedia {
	upload := &httpclient.MercuryUploadMedia{
		Filename:  file.Filename,
		MimeType:  file.MimeType,
		MediaData: file.Data,
	}
	if file.Voice {
		upload.IsVoiceClip = true
		if len(file.Waveform) > 0 {
			upload.WaveformData = &httpclient.WaveformData{
				Amplitudes:        file.Waveform,
				SamplingFrequency: VoiceWaveformSamplingFrequency,
			}
		}
	}
	return upload
}

func newMediaSendResult(threadID, otid, attachmentFBID string, file *mediaFile, message slidetypes.SentMessage) *MediaSendResult {
	var timestampMS int64
	if !message.TimestampMS.IsZero() {
		timestampMS = message.TimestampMS.UnixMilli()
	}
	return &MediaSendResult{
		ProtocolVersion:    ProtocolVersion,
		ThreadID:           threadID,
		OfflineThreadingID: otid,
		AttachmentFBID:     attachmentFBID,
		Filename:           file.Filename,
		MimeType:           file.MimeType,
		SizeBytes:          file.SizeBytes,
		Voice:              file.Voice,
		Waveform:           len(file.Waveform) > 0,
		MessageID:          message.MessageID,
		ID:                 message.ID,
		TimestampMS:        timestampMS,
	}
}

func readMediaFile(path string) (*mediaFile, error) {
	return readMediaFileWithMetadata(path, "", "")
}

func readMediaFileWithMetadata(path, filename, mimeType string) (*mediaFile, error) {
	path = strings.TrimSpace(path)
	if path == "" {
		return nil, errors.New("file path is required")
	}

	info, err := os.Stat(path)
	if err != nil {
		return nil, fmt.Errorf("media file: %w", err)
	}
	if info.IsDir() {
		return nil, errors.New("media path is a directory")
	}
	if info.Size() == 0 {
		return nil, errors.New("media file is empty")
	}
	if info.Size() > MaxMediaBytes {
		return nil, fmt.Errorf("media file is %d bytes; the maximum is %d bytes", info.Size(), MaxMediaBytes)
	}

	data, err := os.ReadFile(path)
	if err != nil {
		return nil, fmt.Errorf("read media file: %w", err)
	}

	name := strings.TrimSpace(filename)
	if name == "" {
		name = filepath.Base(path)
	}
	file, err := newMediaData(name, mimeType, data)
	if err != nil {
		return nil, err
	}
	file.Path = path
	return file, nil
}

func newMediaData(filename, mimeType string, data []byte) (*mediaFile, error) {
	if len(data) == 0 {
		return nil, errors.New("media file is empty")
	}

	filename = filepath.Base(strings.TrimSpace(filename))
	if filename == "" || filename == "." || filename == string(filepath.Separator) {
		filename = "upload"
	}

	detected := mimetype.Detect(data)
	mimeType = strings.TrimSpace(mimeType)
	if mimeType == "" || mimeType == "application/octet-stream" {
		mimeType = detected.String()
	}
	if mimeType == "" || mimeType == "application/octet-stream" {
		if byExtension := mime.TypeByExtension(strings.ToLower(filepath.Ext(filename))); byExtension != "" {
			mimeType = byExtension
		}
	}
	if mimeType == "" {
		mimeType = "application/octet-stream"
	}
	mimeType = normalizeMediaMimeType(mimeType)
	if err := validateMediaType(mimeType); err != nil {
		return nil, err
	}

	limit := maxMediaBytes(mimeType)
	if int64(len(data)) > limit {
		return nil, fmt.Errorf("media file is %d bytes; the limit for %s is %d bytes", len(data), mimeType, limit)
	}

	if filename == "upload" && detected.Extension() != "" {
		filename += detected.Extension()
	}

	return &mediaFile{
		Filename:  filename,
		MimeType:  mimeType,
		SizeBytes: int64(len(data)),
		Data:      data,
	}, nil
}

// Instagram voice notes use audio/mp4, while mimetype reports M4A files as
// audio/x-m4a. Normalize the alias before validation so .m4a uploads reach the
// voice path with the MIME type Instagram expects.
func normalizeMediaMimeType(mimeType string) string {
	if strings.EqualFold(mimeType, "audio/x-m4a") || strings.EqualFold(mimeType, "audio/m4a") {
		return "audio/mp4"
	}
	return mimeType
}

func validateMediaType(mimeType string) error {
	switch mimeType {
	case "image/jpeg", "image/png", "image/gif", "image/webp",
		"video/mp4", "video/quicktime", "video/webm", "video/ogg",
		"audio/mpeg", "audio/mp4", "audio/wav", "audio/x-wav":
		return nil
	}
	if strings.HasPrefix(mimeType, "application/") {
		return nil
	}
	return fmt.Errorf("unsupported media type %q", mimeType)
}

func maxMediaBytes(mimeType string) int64 {
	if strings.HasPrefix(mimeType, "image/") {
		return MaxImageBytes
	}
	return MaxMediaBytes
}

// ErrMediaForbidden marks a CDN response that usually means the signed URL
// expired. Callers can refresh the message and retry once.
var ErrMediaForbidden = errors.New("media download forbidden")

type DownloadResult struct {
	ProtocolVersion string `json:"protocol_version"`
	ThreadID        string `json:"thread_id,omitempty"`
	MessageID       string `json:"message_id,omitempty"`
	PartIndex       int    `json:"part_index"`
	Type            string `json:"type"`
	AttachmentFBID  string `json:"attachment_fbid,omitempty"`
	// MediaID and Shortcode identify a shared reel resolved through the media
	// info endpoint. They are empty for ordinary message attachments.
	MediaID   string `json:"media_id,omitempty"`
	Shortcode string `json:"shortcode,omitempty"`
	MimeType  string `json:"mime_type"`
	Path      string `json:"path"`
	SizeBytes int64  `json:"size_bytes"`
	URL       string `json:"url"`
}

// LoadMessage fetches the newest page and returns one message by IG message ID.
// It is used by the media commands because attachment URLs are not available
// without a thread query. A message from a recently loaded thread page is
// served from the short-lived cache.
func (c *Client) LoadMessage(ctx context.Context, threadID, messageID string) (*MessageView, error) {
	if c == nil || c.inner == nil {
		return nil, errors.New("client is not initialized")
	}
	threadID = strings.TrimSpace(threadID)
	messageID = strings.TrimSpace(messageID)
	if threadID == "" {
		return nil, errors.New("thread ID is required")
	}
	if messageID == "" {
		return nil, errors.New("message ID is required")
	}

	if c.cache != nil {
		if message, ok := c.cache.lookupMessage(threadID, messageID, threadCacheTTL); ok {
			return &message, nil
		}
	}
	return c.loadMessageFresh(ctx, threadID, messageID)
}

// loadMessageFresh bypasses the cache. The downloader uses it when the CDN
// rejects a cached URL, because the retry needs a newly signed URL.
func (c *Client) loadMessageFresh(ctx context.Context, threadID, messageID string) (*MessageView, error) {
	detail, err := c.LoadThread(ctx, threadID, 100)
	if err != nil {
		return nil, err
	}
	message, err := selectMessage(detail.Messages, messageID)
	if err != nil {
		return nil, err
	}
	return &message, nil
}

// DownloadMediaPart downloads one attachment from a message to destPath. The
// attachment URL comes from a fresh thread query, so it has the current expiry.
// If the CDN rejects the URL with 403, the thread is queried once more,
// bypassing the message cache, and the download is retried with the refreshed
// URL.
func (c *Client) DownloadMediaPart(ctx context.Context, threadID, messageID string, partIndex int, destPath string) (*DownloadResult, error) {
	return c.downloadMediaPart(ctx, threadID, messageID, partIndex, destPath, c.LoadMessage, c.loadMessageFresh)
}

type messageLoader func(ctx context.Context, threadID, messageID string) (*MessageView, error)

func (c *Client) downloadMediaPart(ctx context.Context, threadID, messageID string, partIndex int, destPath string, load, refresh messageLoader) (*DownloadResult, error) {
	message, err := load(ctx, threadID, messageID)
	if err != nil {
		return nil, err
	}
	media, err := selectMediaPart(message, partIndex)
	if err != nil {
		return nil, err
	}
	destPath = strings.TrimSpace(destPath)
	if destPath == "" {
		return nil, errors.New("destination path is required")
	}

	mediaURL, downloadType, maxBytes, err := c.mediaDownloadTarget(ctx, media)
	if err != nil {
		return nil, err
	}
	result, err := downloadMediaURL(ctx, mediaURL, downloadType, media.AttachmentFBID, destPath, maxBytes)
	if errors.Is(err, ErrMediaForbidden) && refresh != nil {
		refreshed, refreshErr := refresh(ctx, threadID, messageID)
		if refreshErr != nil {
			return nil, fmt.Errorf("%w (refresh failed: %v)", err, refreshErr)
		}
		media, refreshErr = selectMediaPart(refreshed, partIndex)
		if refreshErr != nil {
			return nil, fmt.Errorf("%w (refresh failed: %v)", err, refreshErr)
		}
		mediaURL, downloadType, maxBytes, refreshErr = c.mediaDownloadTarget(ctx, media)
		if refreshErr != nil {
			return nil, fmt.Errorf("%w (refresh failed: %v)", err, refreshErr)
		}
		result, err = downloadMediaURL(ctx, mediaURL, downloadType, media.AttachmentFBID, destPath, maxBytes)
	}
	if err != nil {
		return nil, err
	}

	result.ThreadID = strings.TrimSpace(threadID)
	result.MessageID = strings.TrimSpace(messageID)
	result.PartIndex = partIndex
	if media.Type == "reel" || media.Type == "post" || media.Type == "story" {
		result.MediaID = media.TargetID
		result.Shortcode = media.Shortcode
	}
	return result, nil
}

// mediaDownloadTarget resolves the URL and limits for one normalized media
// item. Shared reels, posts, and stories carry no playable CDN URL in the DM
// payload, so they are resolved on demand through FetchMedia or FetchReel.
func (c *Client) mediaDownloadTarget(ctx context.Context, media MediaView) (rawURL, downloadType string, maxBytes int64, err error) {
	if media.ViewOnce || media.ViewMode != "" {
		return "", "", 0, errors.New("view-once media can only be viewed in the Instagram app")
	}
	switch media.Type {
	case "reel", "post", "story":
		resolved, resolveErr := c.resolveSharedMedia(ctx, media.TargetID, media.Shortcode, media.TargetURL)
		if resolveErr != nil {
			return "", "", 0, resolveErr
		}
		return resolved.URL, resolved.Type, MaxSharedMediaBytes, nil
	case "link":
		return "", "", 0, errors.New("link attachments are not downloadable media")
	}
	rawURL = firstNonEmpty(media.URL, media.FallbackURL, media.PreviewURL, media.PreviewFallbackURL)
	if rawURL == "" {
		return "", "", 0, errors.New("media attachment has no download URL")
	}
	return rawURL, media.Type, MaxMediaBytes, nil
}

func selectMediaPart(message *MessageView, partIndex int) (MediaView, error) {
	if len(message.Media) == 0 {
		return MediaView{}, errors.New("message has no downloadable media")
	}
	if partIndex < 0 || partIndex >= len(message.Media) {
		return MediaView{}, fmt.Errorf("media part %d is out of range; message has %d part(s)", partIndex, len(message.Media))
	}
	media := message.Media[partIndex]
	if media.ViewOnce || media.ViewMode != "" {
		return MediaView{}, errors.New("view-once media can only be viewed in the Instagram app")
	}
	return media, nil
}

// sharedMediaResolution is the image or video resolved from an XMA share.
type sharedMediaResolution struct {
	URL        string
	Type       string
	Width      int
	Height     int
	DurationMS int
}

type sharedMediaTarget struct {
	mediaID         string
	shortcode       string
	reelID          string
	carouselMediaID string
	isStory         bool
}

func parseSharedMediaTarget(mediaID, shortcode, targetURL string) sharedMediaTarget {
	target := sharedMediaTarget{
		mediaID:   strings.TrimSpace(mediaID),
		shortcode: strings.TrimSpace(shortcode),
	}
	unwrapped := unwrapInstagramRedirect(strings.TrimSpace(targetURL))
	parsed, err := url.Parse(unwrapped)
	if err != nil || parsed == nil {
		return target
	}
	if strings.HasPrefix(parsed.Path, "/stories/") {
		target.isStory = true
		target.reelID = strings.TrimSpace(parsed.Query().Get("reel_id"))
		if target.mediaID == "" {
			if base := strings.TrimSpace(path.Base(parsed.Path)); isNumericID(base) {
				target.mediaID = base
			}
		}
		return target
	}
	target.carouselMediaID = strings.TrimSpace(parsed.Query().Get("carousel_share_child_media_id"))
	if target.shortcode == "" {
		if match := sharedReelPathPattern.FindStringSubmatch(parsed.Path); len(match) > 1 {
			target.shortcode = match[1]
		} else if match := sharedPostPathPattern.FindStringSubmatch(parsed.Path); len(match) > 1 {
			target.shortcode = match[1]
		}
	}
	if target.mediaID == "" {
		if decoded, ok := decodeInstagramShortcode(target.shortcode); ok {
			target.mediaID = decoded
		}
	}
	return target
}

// resolveSharedMedia fetches a shared reel, post, or story's metadata and picks
// the best playable video or image rendition. Called only when the user opens it.
func (c *Client) resolveSharedMedia(ctx context.Context, mediaID, shortcode, targetURL string) (*sharedMediaResolution, error) {
	if c == nil || c.inner == nil {
		return nil, errors.New("client is not initialized")
	}
	target := parseSharedMediaTarget(mediaID, shortcode, targetURL)
	if target.mediaID == "" {
		return nil, errors.New("shared media has no media ID")
	}
	if _, err := c.bootstrap(ctx); err != nil {
		return nil, err
	}

	if target.isStory && target.reelID != "" {
		reelCtx, cancel := context.WithTimeout(ctx, sharedStoryFetchTimeout)
		c.rpcMu.Lock()
		response, err := c.inner.FetchReel(reelCtx, []string{target.reelID}, target.mediaID)
		c.rpcMu.Unlock()
		cancel()
		if err == nil {
			if item, selectErr := selectStoryItem(response, target.reelID, target.mediaID); selectErr == nil {
				if resolved, resolveErr := resolveMediaItem(&item.Items, ""); resolveErr == nil {
					return resolved, nil
				}
			}
		}
		// Fall back to FetchMedia(mediaID) when reels_media returns 500 or
		// omits the shared story item.
	}

	mediaCtx, cancel := context.WithTimeout(ctx, sharedMediaFetchTimeout)
	c.rpcMu.Lock()
	response, err := c.inner.FetchMedia(mediaCtx, target.mediaID, target.shortcode)
	c.rpcMu.Unlock()
	cancel()
	if err != nil {
		return nil, fmt.Errorf("resolve shared media: %w", err)
	}
	if response == nil || len(response.Items) == 0 || response.Items[0] == nil {
		return nil, errors.New("shared media is unavailable")
	}
	return resolveMediaItem(response.Items[0], target.carouselMediaID)
}

func selectStoryItem(response *responses.ReelInfoResponse, reelID, mediaID string) (*responses.ReelItem, error) {
	if response == nil {
		return nil, errors.New("shared story is unavailable")
	}
	reel, ok := response.Reels[reelID]
	if !ok {
		for _, candidate := range response.ReelsMedia {
			if candidate.ID == reelID || len(response.ReelsMedia) == 1 {
				reel = candidate
				ok = true
				break
			}
		}
	}
	if !ok || len(reel.Items) == 0 {
		return nil, errors.New("shared story is unavailable")
	}
	for _, item := range reel.Items {
		if item == nil {
			continue
		}
		if item.Pk.String() == mediaID || item.ID == mediaID || strings.HasPrefix(item.ID, mediaID+"_") {
			return item, nil
		}
	}
	return nil, errors.New("shared story is unavailable")
}

func resolveMediaItem(item *responses.Items, carouselMediaID string) (*sharedMediaResolution, error) {
	if item == nil {
		return nil, errors.New("shared media is unavailable")
	}
	if carouselMediaID != "" && len(item.CarouselMedia) > 0 {
		for _, subitem := range item.CarouselMedia {
			if subitem == nil {
				continue
			}
			if subitem.Pk.String() == carouselMediaID || subitem.ID == carouselMediaID || strings.Contains(subitem.ID, carouselMediaID) {
				item = subitem
				break
			}
		}
	}
	if rawURL, width, height := bestVideoVersion(item.VideoVersions); rawURL != "" {
		return &sharedMediaResolution{
			URL:        rawURL,
			Type:       "video",
			Width:      width,
			Height:     height,
			DurationMS: int(item.VideoDuration * 1000),
		}, nil
	}
	if rawURL, width, height := bestImageVersion(item.ImageVersions2.Candidates); rawURL != "" {
		return &sharedMediaResolution{
			URL:    rawURL,
			Type:   "image",
			Width:  width,
			Height: height,
		}, nil
	}
	for _, subitem := range item.CarouselMedia {
		if subitem != nil {
			return resolveMediaItem(subitem, "")
		}
	}
	return nil, errors.New("shared media has no playable media")
}

// bestImageVersion picks the highest-resolution image candidate with a URL.
func bestImageVersion(candidates []responses.Candidates) (rawURL string, width, height int) {
	var best *responses.Candidates
	for index := range candidates {
		candidate := &candidates[index]
		if candidate.URL == "" {
			continue
		}
		if best == nil || candidate.Width*candidate.Height > best.Width*best.Height {
			best = candidate
		}
	}
	if best == nil {
		return "", 0, 0
	}
	return best.URL, best.Width, best.Height
}

// bestVideoVersion prefers the largest rendition up to 1080p. If every
// rendition is larger, it picks the smallest one so a 4K stream is not
// downloaded into the chat media cache by accident.
func bestVideoVersion(versions []responses.VideoVersions) (rawURL string, width, height int) {
	var best *responses.VideoVersions
	var smallest *responses.VideoVersions
	for index := range versions {
		version := &versions[index]
		if version.URL == "" {
			continue
		}
		area := version.Width * version.Height
		if version.Width <= 1080 && (best == nil || area > best.Width*best.Height) {
			best = version
		}
		if smallest == nil || area < smallest.Width*smallest.Height {
			smallest = version
		}
	}
	if best == nil {
		best = smallest
	}
	if best == nil {
		return "", 0, 0
	}
	return best.URL, best.Width, best.Height
}

// DownloadSharedMedia downloads a shared reel, post, or story by its Instagram
// media ID and share URL. It does not need the source thread or message, so
// clients can open shares older than the newest thread page.
func (c *Client) DownloadSharedMedia(ctx context.Context, mediaID, shortcode, targetURL, destPath string) (*DownloadResult, error) {
	if c == nil || c.inner == nil {
		return nil, errors.New("client is not initialized")
	}
	destPath = strings.TrimSpace(destPath)
	if destPath == "" {
		return nil, errors.New("destination path is required")
	}

	resolved, err := c.resolveSharedMedia(ctx, mediaID, shortcode, targetURL)
	if err != nil {
		return nil, err
	}
	result, err := downloadMediaURL(ctx, resolved.URL, resolved.Type, "", destPath, MaxSharedMediaBytes)
	if errors.Is(err, ErrMediaForbidden) {
		resolved, refreshErr := c.resolveSharedMedia(ctx, mediaID, shortcode, targetURL)
		if refreshErr != nil {
			return nil, fmt.Errorf("%w (refresh failed: %v)", err, refreshErr)
		}
		result, err = downloadMediaURL(ctx, resolved.URL, resolved.Type, "", destPath, MaxSharedMediaBytes)
	}
	if err != nil {
		return nil, err
	}

	result.MediaID = strings.TrimSpace(mediaID)
	result.Shortcode = strings.TrimSpace(shortcode)
	return result, nil
}

func downloadMediaURL(ctx context.Context, rawURL, mediaType, attachmentFBID, destPath string, maxBytes int64) (*DownloadResult, error) {
	request, err := http.NewRequestWithContext(ctx, http.MethodGet, rawURL, nil)
	if err != nil {
		return nil, fmt.Errorf("prepare media download: %w", err)
	}
	setDownloadHeaders(request, mediaType)

	response, err := http.DefaultClient.Do(request)
	if err != nil {
		return nil, fmt.Errorf("download media: %w", err)
	}
	defer response.Body.Close()

	if response.StatusCode == http.StatusForbidden {
		return nil, ErrMediaForbidden
	}
	if response.StatusCode < 200 || response.StatusCode >= 300 {
		return nil, fmt.Errorf("media download returned HTTP %d", response.StatusCode)
	}
	if response.ContentLength > maxBytes {
		return nil, fmt.Errorf("media is %d bytes; the download limit is %d bytes", response.ContentLength, maxBytes)
	}

	// Stream to a temp file next to the destination so a large reel is never
	// buffered in memory and a failed download cannot leave a partial file.
	// The .download suffix keeps the app's media cache from treating a stale
	// partial file as a finished one.
	temp, err := os.CreateTemp(filepath.Dir(destPath), ".instadm-media-*.download")
	if err != nil {
		return nil, fmt.Errorf("write media file: %w", err)
	}
	tempPath := temp.Name()
	renamed := false
	defer func() {
		if !renamed {
			_ = temp.Close()
			_ = os.Remove(tempPath)
		}
	}()

	size, err := io.Copy(temp, io.LimitReader(response.Body, maxBytes+1))
	if err != nil {
		return nil, fmt.Errorf("read media response: %w", err)
	}
	if size > maxBytes {
		return nil, fmt.Errorf("media exceeds the %d byte download limit", maxBytes)
	}
	if size == 0 {
		return nil, errors.New("media response is empty")
	}

	mimeType := response.Header.Get("Content-Type")
	if index := strings.IndexByte(mimeType, ';'); index >= 0 {
		mimeType = mimeType[:index]
	}
	mimeType = strings.TrimSpace(mimeType)
	if mimeType == "" || mimeType == "application/octet-stream" {
		header := make([]byte, 512)
		n, _ := temp.ReadAt(header, 0)
		mimeType = http.DetectContentType(header[:n])
	}

	if err := temp.Close(); err != nil {
		return nil, fmt.Errorf("write media file: %w", err)
	}
	if err := os.Rename(tempPath, destPath); err != nil {
		return nil, fmt.Errorf("write media file: %w", err)
	}
	renamed = true

	return &DownloadResult{
		ProtocolVersion: ProtocolVersion,
		Type:            mediaType,
		AttachmentFBID:  attachmentFBID,
		MimeType:        mimeType,
		Path:            destPath,
		SizeBytes:       size,
		URL:             rawURL,
	}, nil
}

func setDownloadHeaders(request *http.Request, mediaType string) {
	request.Header.Set("Accept", "*/*")
	destination := "empty"
	switch mediaType {
	case "image":
		request.Header.Set("Accept", "image/avif,image/webp,*/*")
		destination = "image"
	case "video":
		destination = "video"
	case "audio":
		destination = "audio"
	}
	request.Header.Set("Sec-Fetch-Dest", destination)
	request.Header.Set("Sec-Fetch-Mode", "no-cors")
	request.Header.Set("Sec-Fetch-Site", "cross-site")
	request.Header.Set("User-Agent", useragent.UserAgent)
	request.Header.Set("sec-ch-ua", useragent.SecCHUserAgent)
	request.Header.Set("sec-ch-ua-platform", useragent.SecCHPlatform)
}
