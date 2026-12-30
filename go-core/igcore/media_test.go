package igcore

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"image"
	"image/color"
	"image/png"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"go.mau.fi/mautrix-meta/pkg/instameow"
	"go.mau.fi/mautrix-meta/pkg/instameow/slidetypes"
	"go.mau.fi/mautrix-meta/pkg/messagix/responses"
	"go.mau.fi/util/jsontime"
)

func TestMaxMediaBytes(t *testing.T) {
	if got := maxMediaBytes("image/png"); got != MaxImageBytes {
		t.Errorf("image limit = %d, want %d", got, MaxImageBytes)
	}
	if got := maxMediaBytes("video/mp4"); got != MaxMediaBytes {
		t.Errorf("video limit = %d, want %d", got, MaxMediaBytes)
	}
	if got := maxMediaBytes("application/pdf"); got != MaxMediaBytes {
		t.Errorf("file limit = %d, want %d", got, MaxMediaBytes)
	}
}

func TestBuildSendMediaRequest(t *testing.T) {
	request := buildSendMediaRequest("thread-id", "attachment-id", "", "otid-1")
	if request.AttachmentFBID != "attachment-id" || request.ThreadID != "thread-id" || request.OfflineThreadingID != "otid-1" {
		t.Errorf("request = %+v", request)
	}
	if request.ReplyToMessageID != nil {
		t.Errorf("reply_to_message_id = %v, want nil", request.ReplyToMessageID)
	}

	withReply := buildSendMediaRequest("thread-id", "attachment-id", "message-id", "otid-1")
	if withReply.ReplyToMessageID == nil || *withReply.ReplyToMessageID != "message-id" {
		t.Errorf("reply_to_message_id = %v", withReply.ReplyToMessageID)
	}
}

func TestNewMediaSendResult(t *testing.T) {
	file := &mediaFile{
		Filename:  "photo.png",
		MimeType:  "image/png",
		SizeBytes: 1234,
	}
	message := slidetypes.SentMessage{
		MessageID:   "message-id",
		ID:          "internal-id",
		TimestampMS: jsontime.UnixMilliString{Time: time.UnixMilli(1_700_000_000_000)},
	}

	result := newMediaSendResult("thread-id", "otid-1", "attachment-id", file, message)
	if result.ProtocolVersion != ProtocolVersion || result.ThreadID != "thread-id" || result.OfflineThreadingID != "otid-1" {
		t.Errorf("result = %+v", result)
	}
	if result.AttachmentFBID != "attachment-id" || result.Filename != "photo.png" || result.MimeType != "image/png" || result.SizeBytes != 1234 {
		t.Errorf("result file fields = %+v", result)
	}
	if result.MessageID != "message-id" || result.ID != "internal-id" || result.TimestampMS != 1_700_000_000_000 {
		t.Errorf("result message fields = %+v", result)
	}
}

func TestNewMediaData(t *testing.T) {
	data := encodeTestPNG(t)
	file, err := newMediaData("photo.bin", "", data)
	if err != nil {
		t.Fatalf("newMediaData: %v", err)
	}
	if file.Filename != "photo.bin" || file.MimeType != "image/png" {
		t.Errorf("file = %+v", file)
	}
	if file.SizeBytes != int64(len(data)) || len(file.Data) != len(data) {
		t.Errorf("size/data = %d/%d, want %d", file.SizeBytes, len(file.Data), len(data))
	}

	unnamed, err := newMediaData("", "", data)
	if err != nil {
		t.Fatalf("newMediaData unnamed: %v", err)
	}
	if unnamed.Filename != "upload.png" {
		t.Errorf("unnamed filename = %q, want upload.png", unnamed.Filename)
	}
}

func TestSendMediaBytesValidation(t *testing.T) {
	client := &Client{inner: &instameow.Client{}}
	pngData := encodeTestPNG(t)

	if _, err := client.SendMediaBytes(context.Background(), "", "photo.png", "image/png", pngData, "", ""); err == nil || !strings.Contains(err.Error(), "thread ID is required") {
		t.Errorf("empty thread error = %v", err)
	}
	if _, err := client.SendMediaBytes(context.Background(), "not-a-number", "photo.png", "image/png", pngData, "", ""); err == nil || !strings.Contains(err.Error(), "numeric") {
		t.Errorf("non-numeric thread error = %v", err)
	}
	if _, err := client.SendMediaBytes(context.Background(), "123", "photo.png", "image/png", nil, "", ""); err == nil || !strings.Contains(err.Error(), "empty") {
		t.Errorf("empty data error = %v", err)
	}
	if _, err := client.SendMediaBytes(context.Background(), "123", "page.html", "text/html", []byte("<!doctype html>"), "", ""); err == nil || !strings.Contains(err.Error(), "unsupported media type") {
		t.Errorf("unsupported type error = %v", err)
	}
}

func TestReadMediaFile(t *testing.T) {
	path := writeTestPNG(t)

	file, err := readMediaFile(path)
	if err != nil {
		t.Fatalf("readMediaFile: %v", err)
	}
	if file.Filename != "test.png" {
		t.Errorf("filename = %q", file.Filename)
	}
	if file.MimeType != "image/png" {
		t.Errorf("mime type = %q", file.MimeType)
	}
	if file.SizeBytes == 0 || len(file.Data) == 0 {
		t.Errorf("empty media data: size=%d data=%d", file.SizeBytes, len(file.Data))
	}
}

func TestValidateMediaType(t *testing.T) {
	for _, mimeType := range []string{
		"image/jpeg", "image/png", "image/gif", "image/webp",
		"video/mp4", "video/quicktime", "video/webm", "video/ogg",
		"audio/mpeg", "audio/mp4", "audio/wav", "audio/x-wav",
		"application/pdf", "application/octet-stream",
	} {
		if err := validateMediaType(mimeType); err != nil {
			t.Errorf("validateMediaType(%q) = %v", mimeType, err)
		}
	}
	for _, mimeType := range []string{"text/html", "image/svg+xml"} {
		if err := validateMediaType(mimeType); err == nil {
			t.Errorf("validateMediaType(%q) accepted unsupported type", mimeType)
		}
	}
}

func TestReadMediaFileUnsupported(t *testing.T) {
	path := filepath.Join(t.TempDir(), "page.html")
	if err := os.WriteFile(path, []byte("<!doctype html><title>test</title>"), 0o600); err != nil {
		t.Fatalf("write HTML: %v", err)
	}
	if _, err := readMediaFile(path); err == nil || !strings.Contains(err.Error(), "unsupported media type") {
		t.Errorf("error = %v, want unsupported media type", err)
	}
}

func TestReadMediaFileValidation(t *testing.T) {
	if _, err := readMediaFile(""); err == nil || !strings.Contains(err.Error(), "file path is required") {
		t.Errorf("empty path error = %v", err)
	}
	if _, err := readMediaFile(t.TempDir()); err == nil || !strings.Contains(err.Error(), "directory") {
		t.Errorf("directory error = %v", err)
	}
	empty := filepath.Join(t.TempDir(), "empty.png")
	if err := os.WriteFile(empty, nil, 0o600); err != nil {
		t.Fatalf("write empty file: %v", err)
	}
	if _, err := readMediaFile(empty); err == nil || !strings.Contains(err.Error(), "empty") {
		t.Errorf("empty file error = %v", err)
	}
}

func TestSendMediaValidation(t *testing.T) {
	client := &Client{inner: &instameow.Client{}}

	if _, err := client.SendMedia(context.Background(), "", "file.png", "", ""); err == nil || !strings.Contains(err.Error(), "thread ID is required") {
		t.Errorf("empty thread error = %v", err)
	}
	if _, err := client.SendMedia(context.Background(), "not-a-number", "file.png", "", ""); err == nil || !strings.Contains(err.Error(), "numeric") {
		t.Errorf("non-numeric thread error = %v", err)
	}
	if _, err := client.SendMedia(context.Background(), "123", "", "", ""); err == nil || !strings.Contains(err.Error(), "file path is required") {
		t.Errorf("empty file error = %v", err)
	}
}

func writeTestPNG(t *testing.T) string {
	t.Helper()
	path := filepath.Join(t.TempDir(), "test.png")
	if err := os.WriteFile(path, encodeTestPNG(t), 0o600); err != nil {
		t.Fatalf("write PNG: %v", err)
	}
	return path
}

func encodeTestPNG(t *testing.T) []byte {
	t.Helper()
	var buffer bytes.Buffer
	img := image.NewRGBA(image.Rect(0, 0, 2, 2))
	img.Set(0, 0, color.RGBA{R: 255, A: 255})
	img.Set(1, 0, color.RGBA{G: 255, A: 255})
	img.Set(0, 1, color.RGBA{B: 255, A: 255})
	if err := png.Encode(&buffer, img); err != nil {
		t.Fatalf("encode PNG: %v", err)
	}
	return buffer.Bytes()
}

func TestLoadMessageValidation(t *testing.T) {
	client := &Client{inner: &instameow.Client{}}
	if _, err := client.LoadMessage(context.Background(), "", "message-id"); err == nil || !strings.Contains(err.Error(), "thread ID is required") {
		t.Errorf("empty thread error = %v", err)
	}
	if _, err := client.LoadMessage(context.Background(), "thread-id", ""); err == nil || !strings.Contains(err.Error(), "message ID is required") {
		t.Errorf("empty message error = %v", err)
	}
}

func TestDownloadMediaPartValidation(t *testing.T) {
	var nilClient *Client
	if _, err := nilClient.DownloadMediaPart(context.Background(), "thread-id", "message-id", 0, "out.png"); err == nil || !strings.Contains(err.Error(), "client is not initialized") {
		t.Errorf("nil client error = %v", err)
	}

	client := &Client{inner: &instameow.Client{}}
	if _, err := client.DownloadMediaPart(context.Background(), "thread-id", "", 0, "out.png"); err == nil || !strings.Contains(err.Error(), "message ID is required") {
		t.Errorf("empty message error = %v", err)
	}
}

func TestSelectMediaPartRefusesViewOnce(t *testing.T) {
	message := &MessageView{Media: []MediaView{{
		Type:     "image",
		URL:      "https://cdn.example/full.jpg",
		ViewOnce: true,
		ViewMode: "viewed",
	}}}
	_, err := selectMediaPart(message, 0)
	if err == nil || !strings.Contains(err.Error(), "view-once media can only be viewed") {
		t.Errorf("view-once error = %v", err)
	}
}

func TestUnknownOrContradictoryLimitedMediaCannotDownload(t *testing.T) {
	client := &Client{}
	for _, mode := range []string{"viewed", "replayed", "unknown", "future"} {
		media := MediaView{Type: "image", URL: "https://cdn.example/full.jpg", ViewMode: mode}
		if _, err := selectMediaPart(&MessageView{Media: []MediaView{media}}, 0); err == nil {
			t.Fatalf("selected limited media with mode %q", mode)
		}
		if _, _, _, err := client.mediaDownloadTarget(context.Background(), media); err == nil {
			t.Fatalf("resolved limited media with mode %q", mode)
		}
	}
}

func TestSelectMediaPartAllowsReelWithoutURL(t *testing.T) {
	message := &MessageView{Media: []MediaView{{
		Type:      "reel",
		TargetID:  "123456789",
		Shortcode: "ABC_123",
	}}}
	media, err := selectMediaPart(message, 0)
	if err != nil {
		t.Fatalf("selectMediaPart: %v", err)
	}
	if media.Type != "reel" || media.TargetID != "123456789" || media.Shortcode != "ABC_123" {
		t.Errorf("media = %+v", media)
	}
}

func TestMediaDownloadTargetRejectsLink(t *testing.T) {
	client := &Client{}
	_, _, _, err := client.mediaDownloadTarget(context.Background(), MediaView{
		Type: "link",
		URL:  "https://www.instagram.com/p/POST123/",
	})
	if err == nil || !strings.Contains(err.Error(), "not downloadable media") {
		t.Errorf("link error = %v", err)
	}
}

func TestMediaDownloadTargetDownloadsMusicPreview(t *testing.T) {
	client := &Client{}
	const previewURL = "https://cdn.example.invalid/preview.mp4"
	rawURL, downloadType, maxBytes, err := client.mediaDownloadTarget(context.Background(), MediaView{
		Type: "music",
		URL:  previewURL,
	})
	if err != nil {
		t.Fatalf("mediaDownloadTarget: %v", err)
	}
	if rawURL != previewURL {
		t.Errorf("url = %q, want %q", rawURL, previewURL)
	}
	if downloadType != "music" {
		t.Errorf("download type = %q, want music", downloadType)
	}
	if maxBytes != MaxMediaBytes {
		t.Errorf("max bytes = %d, want %d", maxBytes, MaxMediaBytes)
	}
}

func TestBestVideoVersion(t *testing.T) {
	cases := []struct {
		name      string
		versions  []responses.VideoVersions
		wantURL   string
		wantWidth int
	}{
		{
			name: "prefers 1080p over 720p",
			versions: []responses.VideoVersions{
				{URL: "https://cdn.example/720.mp4", Width: 720, Height: 1280},
				{URL: "https://cdn.example/1080.mp4", Width: 1080, Height: 1920},
			},
			wantURL:   "https://cdn.example/1080.mp4",
			wantWidth: 1080,
		},
		{
			name: "skips 4K when a smaller rendition exists",
			versions: []responses.VideoVersions{
				{URL: "https://cdn.example/4k.mp4", Width: 2160, Height: 3840},
				{URL: "https://cdn.example/720.mp4", Width: 720, Height: 1280},
			},
			wantURL:   "https://cdn.example/720.mp4",
			wantWidth: 720,
		},
		{
			name: "falls back to the smallest rendition when all are large",
			versions: []responses.VideoVersions{
				{URL: "https://cdn.example/4k.mp4", Width: 2160, Height: 3840},
				{URL: "https://cdn.example/1440.mp4", Width: 1440, Height: 2560},
			},
			wantURL:   "https://cdn.example/1440.mp4",
			wantWidth: 1440,
		},
		{
			name: "skips empty URLs",
			versions: []responses.VideoVersions{
				{URL: "", Width: 1080, Height: 1920},
				{URL: "https://cdn.example/720.mp4", Width: 720, Height: 1280},
			},
			wantURL:   "https://cdn.example/720.mp4",
			wantWidth: 720,
		},
		{
			name:     "empty versions",
			versions: nil,
		},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			rawURL, width, _ := bestVideoVersion(tc.versions)
			if rawURL != tc.wantURL || width != tc.wantWidth {
				t.Errorf("url/width = %q/%d, want %q/%d", rawURL, width, tc.wantURL, tc.wantWidth)
			}
		})
	}
}

func TestResolveMediaItem(t *testing.T) {
	t.Run("prefers video over image when both exist", func(t *testing.T) {
		item := &responses.Items{
			VideoVersions: []responses.VideoVersions{
				{URL: "https://cdn.example/video.mp4", Width: 720, Height: 1280},
			},
			ImageVersions2: responses.ImageVersions2{
				Candidates: []responses.Candidates{
					{URL: "https://cdn.example/cover.jpg", Width: 1080, Height: 1920},
				},
			},
			VideoDuration: 12.5,
		}
		got, err := resolveMediaItem(item, "")
		if err != nil {
			t.Fatalf("resolveMediaItem: %v", err)
		}
		if got.Type != "video" || got.URL != "https://cdn.example/video.mp4" || got.DurationMS != 12500 {
			t.Errorf("got = %+v", got)
		}
	})

	t.Run("picks largest image candidate for photo post", func(t *testing.T) {
		item := &responses.Items{
			ImageVersions2: responses.ImageVersions2{
				Candidates: []responses.Candidates{
					{URL: "https://cdn.example/small.jpg", Width: 320, Height: 400},
					{URL: "https://cdn.example/full.jpg", Width: 1080, Height: 1350},
				},
			},
		}
		got, err := resolveMediaItem(item, "")
		if err != nil {
			t.Fatalf("resolveMediaItem: %v", err)
		}
		if got.Type != "image" || got.URL != "https://cdn.example/full.jpg" || got.Width != 1080 || got.Height != 1350 {
			t.Errorf("got = %+v", got)
		}
	})

	t.Run("selects matching carousel child slide", func(t *testing.T) {
		item := &responses.Items{
			CarouselMedia: []*responses.Items{
				{
					ID: "111_999",
					Pk: json.Number("111"),
					ImageVersions2: responses.ImageVersions2{
						Candidates: []responses.Candidates{
							{URL: "https://cdn.example/slide1.jpg", Width: 1080, Height: 1080},
						},
					},
				},
				{
					ID: "222_999",
					Pk: json.Number("222"),
					VideoVersions: []responses.VideoVersions{
						{URL: "https://cdn.example/slide2.mp4", Width: 720, Height: 900},
					},
				},
			},
		}
		got, err := resolveMediaItem(item, "222")
		if err != nil {
			t.Fatalf("resolveMediaItem: %v", err)
		}
		if got.Type != "video" || got.URL != "https://cdn.example/slide2.mp4" {
			t.Errorf("got = %+v, want slide 2 video", got)
		}
	})

	t.Run("falls back to first carousel slide when parent has no media", func(t *testing.T) {
		item := &responses.Items{
			CarouselMedia: []*responses.Items{
				{
					ID: "111_999",
					ImageVersions2: responses.ImageVersions2{
						Candidates: []responses.Candidates{
							{URL: "https://cdn.example/slide1.jpg", Width: 1080, Height: 1080},
						},
					},
				},
			},
		}
		got, err := resolveMediaItem(item, "")
		if err != nil {
			t.Fatalf("resolveMediaItem: %v", err)
		}
		if got.Type != "image" || got.URL != "https://cdn.example/slide1.jpg" {
			t.Errorf("got = %+v, want slide 1 image", got)
		}
	})

	t.Run("errors when item has no media", func(t *testing.T) {
		if _, err := resolveMediaItem(&responses.Items{}, ""); err == nil {
			t.Error("expected error for empty media item")
		}
	})
}

func TestSelectStoryItem(t *testing.T) {
	first := &responses.ReelItem{Items: responses.Items{Pk: json.Number("100"), ID: "100_42"}}
	second := &responses.ReelItem{Items: responses.Items{Pk: json.Number("200"), ID: "200_42"}}

	t.Run("matches story by pk in Reels map", func(t *testing.T) {
		resp := &responses.ReelInfoResponse{
			Reels: map[string]responses.ReelInfo{
				"42": {ID: "42", Items: []*responses.ReelItem{first, second}},
			},
		}
		got, err := selectStoryItem(resp, "42", "200")
		if err != nil {
			t.Fatalf("selectStoryItem: %v", err)
		}
		if got.Pk.String() != "200" {
			t.Errorf("pk = %q, want 200", got.Pk)
		}
	})

	t.Run("falls back to ReelsMedia slice", func(t *testing.T) {
		resp := &responses.ReelInfoResponse{
			ReelsMedia: []responses.ReelInfo{
				{ID: "42", Items: []*responses.ReelItem{second}},
			},
		}
		got, err := selectStoryItem(resp, "42", "200")
		if err != nil {
			t.Fatalf("selectStoryItem: %v", err)
		}
		if got.Pk.String() != "200" {
			t.Errorf("pk = %q, want 200", got.Pk)
		}
	})

	t.Run("errors when story item is absent", func(t *testing.T) {
		resp := &responses.ReelInfoResponse{
			Reels: map[string]responses.ReelInfo{
				"42": {ID: "42", Items: []*responses.ReelItem{first}},
			},
		}
		if _, err := selectStoryItem(resp, "42", "999"); err == nil {
			t.Error("expected error for missing story item")
		}
	})
}

func TestParseSharedMediaTarget(t *testing.T) {
	t.Run("story URL with reel_id", func(t *testing.T) {
		parsed := parseSharedMediaTarget("", "", "https://www.instagram.com/stories/alice/123456/?reel_id=789")
		if !parsed.isStory || parsed.mediaID != "123456" || parsed.reelID != "789" {
			t.Errorf("parsed = %+v", parsed)
		}
	})

	t.Run("carousel post URL extracts child ID and shortcode", func(t *testing.T) {
		parsed := parseSharedMediaTarget("987", "", "https://www.instagram.com/p/POST_1/?carousel_share_child_media_id=555")
		if parsed.isStory || parsed.mediaID != "987" || parsed.shortcode != "POST_1" || parsed.carouselMediaID != "555" {
			t.Errorf("parsed = %+v", parsed)
		}
	})

	t.Run("missing media ID derives from reel shortcode", func(t *testing.T) {
		shortcode, expectedID := randomTestShortcodeAndID(t)
		parsed := parseSharedMediaTarget("", "", "https://www.instagram.com/reel/"+shortcode+"/")
		if parsed.isStory || parsed.mediaID != expectedID || parsed.shortcode != shortcode {
			t.Errorf("parsed = %+v, want media ID %s and shortcode %s", parsed, expectedID, shortcode)
		}
	})
}

func TestDownloadMediaURL(t *testing.T) {
	pngData := encodeTestPNG(t)
	var fetchDestination string
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		fetchDestination = r.Header.Get("Sec-Fetch-Dest")
		if r.Header.Get("User-Agent") == "" {
			t.Error("download request has no user agent")
		}
		if !strings.Contains(r.Header.Get("Accept"), "image/") {
			t.Errorf("accept header = %q", r.Header.Get("Accept"))
		}
		w.Header().Set("Content-Type", "image/png")
		_, _ = w.Write(pngData)
	}))
	defer server.Close()

	dest := filepath.Join(t.TempDir(), "downloaded.png")
	result, err := downloadMediaURL(context.Background(), server.URL, "image", "fbid-1", dest, MaxMediaBytes)
	if err != nil {
		t.Fatalf("downloadMediaURL: %v", err)
	}
	if result.Type != "image" || result.AttachmentFBID != "fbid-1" || result.MimeType != "image/png" {
		t.Errorf("result = %+v", result)
	}
	if result.SizeBytes != int64(len(pngData)) {
		t.Errorf("size = %d, want %d", result.SizeBytes, len(pngData))
	}
	if fetchDestination != "image" {
		t.Errorf("sec-fetch-dest = %q, want image", fetchDestination)
	}
	data, err := os.ReadFile(dest)
	if err != nil {
		t.Fatalf("read downloaded file: %v", err)
	}
	if !bytes.Equal(data, pngData) {
		t.Error("downloaded bytes differ from source")
	}
}

func TestDownloadMediaURLDetectMIME(t *testing.T) {
	pngData := encodeTestPNG(t)
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/octet-stream")
		_, _ = w.Write(pngData)
	}))
	defer server.Close()

	dest := filepath.Join(t.TempDir(), "downloaded.bin")
	result, err := downloadMediaURL(context.Background(), server.URL, "image", "", dest, MaxMediaBytes)
	if err != nil {
		t.Fatalf("downloadMediaURL: %v", err)
	}
	if result.MimeType != "image/png" {
		t.Errorf("mime type = %q, want image/png", result.MimeType)
	}
}

func TestDownloadMediaURLLimit(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		// Flush before writing so the response has no Content-Length and the
		// streaming limit is what rejects it.
		w.WriteHeader(http.StatusOK)
		w.(http.Flusher).Flush()
		_, _ = w.Write(make([]byte, 32))
	}))
	defer server.Close()

	dir := t.TempDir()
	dest := filepath.Join(dir, "too-large.bin")
	if _, err := downloadMediaURL(context.Background(), server.URL, "image", "", dest, 16); err == nil || !strings.Contains(err.Error(), "limit") {
		t.Errorf("error = %v, want size limit", err)
	}
	entries, err := os.ReadDir(dir)
	if err != nil {
		t.Fatalf("read temp dir: %v", err)
	}
	if len(entries) != 0 {
		t.Errorf("failed download left files behind: %v", entries)
	}
}

func TestDownloadMediaURLHTTPError(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		http.Error(w, "forbidden", http.StatusForbidden)
	}))
	defer server.Close()

	dest := filepath.Join(t.TempDir(), "forbidden.bin")
	if _, err := downloadMediaURL(context.Background(), server.URL, "image", "", dest, MaxMediaBytes); !errors.Is(err, ErrMediaForbidden) {
		t.Errorf("error = %v, want ErrMediaForbidden", err)
	}
}

func TestDownloadMediaPartRefreshesForbiddenURL(t *testing.T) {
	pngData := encodeTestPNG(t)
	var oldHits, newHits atomic.Int32
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/old":
			oldHits.Add(1)
			http.Error(w, "forbidden", http.StatusForbidden)
		case "/new":
			newHits.Add(1)
			w.Header().Set("Content-Type", "image/png")
			_, _ = w.Write(pngData)
		default:
			http.NotFound(w, r)
		}
	}))
	defer server.Close()

	loads := 0
	loader := func(ctx context.Context, threadID, messageID string) (*MessageView, error) {
		loads++
		return &MessageView{
			ID: messageID,
			Media: []MediaView{
				{Type: "image", URL: server.URL + "/old"},
			},
		}, nil
	}
	refreshes := 0
	refresh := func(ctx context.Context, threadID, messageID string) (*MessageView, error) {
		refreshes++
		return &MessageView{
			ID: messageID,
			Media: []MediaView{
				{Type: "image", URL: server.URL + "/new"},
			},
		}, nil
	}

	dest := filepath.Join(t.TempDir(), "refreshed.png")
	result, err := (&Client{}).downloadMediaPart(context.Background(), "thread-id", "message-id", 0, dest, loader, refresh)
	if err != nil {
		t.Fatalf("downloadMediaPart: %v", err)
	}
	if loads != 1 || refreshes != 1 {
		t.Errorf("loads/refreshes = %d/%d, want 1/1", loads, refreshes)
	}
	if oldHits.Load() != 1 || newHits.Load() != 1 {
		t.Errorf("hits old/new = %d/%d, want 1/1", oldHits.Load(), newHits.Load())
	}
	if result.URL != server.URL+"/new" {
		t.Errorf("result URL = %q, want refreshed URL", result.URL)
	}
	data, err := os.ReadFile(dest)
	if err != nil {
		t.Fatalf("read downloaded file: %v", err)
	}
	if !bytes.Equal(data, pngData) {
		t.Error("downloaded bytes differ from source")
	}
}

func TestParseVoiceWaveform(t *testing.T) {
	amplitudes, err := parseVoiceWaveform(`[0, 0.25, 2, -1, "x"]`)
	if err == nil {
		t.Fatal("expected a type error for a string amplitude")
	}
	_ = amplitudes

	amplitudes, err = parseVoiceWaveform(`[0, 0.25, 2, -1]`)
	if err != nil {
		t.Fatalf("parseVoiceWaveform: %v", err)
	}
	want := []float64{0, 0.25, 1, 0}
	if len(amplitudes) != len(want) {
		t.Fatalf("amplitudes = %v, want %v", amplitudes, want)
	}
	for index := range want {
		if amplitudes[index] != want[index] {
			t.Errorf("amplitudes[%d] = %v, want %v", index, amplitudes[index], want[index])
		}
	}

	empty, err := parseVoiceWaveform("  ")
	if err != nil || empty != nil {
		t.Errorf("empty waveform = %v, %v; want nil, nil", empty, err)
	}
}

func TestParseVoiceWaveformCapsSamples(t *testing.T) {
	raw := strings.Repeat("0.5,", maxVoiceWaveformSamples+20) + "0.5"
	amplitudes, err := parseVoiceWaveform("[" + raw + "]")
	if err != nil {
		t.Fatalf("parseVoiceWaveform: %v", err)
	}
	if len(amplitudes) != maxVoiceWaveformSamples {
		t.Errorf("sample count = %d, want %d", len(amplitudes), maxVoiceWaveformSamples)
	}
}

func TestPrepareVoiceFile(t *testing.T) {
	if err := prepareVoiceFile(nil); err == nil {
		t.Error("nil file should fail")
	}
	if err := prepareVoiceFile(&mediaFile{MimeType: "image/png"}); err == nil || !strings.Contains(err.Error(), "voice notes must be audio") {
		t.Errorf("image voice error = %v", err)
	}
	file := &mediaFile{MimeType: "audio/mp4"}
	if err := prepareVoiceFile(file); err != nil {
		t.Fatalf("prepareVoiceFile: %v", err)
	}
	if !file.Voice {
		t.Error("file.Voice = false, want true")
	}
}

func TestSendVoiceBytesValidation(t *testing.T) {
	client := &Client{inner: &instameow.Client{}}
	if _, err := client.SendVoiceBytes(context.Background(), "123", "voice.m4a", "audio/mp4", []byte("abc"), "", "", ""); err == nil {
		t.Error("expected a transport error, not a validation error")
	} else if strings.Contains(err.Error(), "voice notes must be audio") {
		t.Errorf("audio was rejected: %v", err)
	}
	if _, err := client.SendVoiceBytes(context.Background(), "123", "voice.png", "image/png", encodeTestPNG(t), "", "", ""); err == nil || !strings.Contains(err.Error(), "voice notes must be audio") {
		t.Errorf("image voice error = %v", err)
	}
	if _, err := client.SendVoiceBytes(context.Background(), "123", "voice.m4a", "audio/mp4", []byte("abc"), "[oops", "", ""); err == nil || !strings.Contains(err.Error(), "JSON array") {
		t.Errorf("bad waveform error = %v", err)
	}
}

func TestNewMercuryUploadVoice(t *testing.T) {
	plain := newMercuryUpload(&mediaFile{Filename: "photo.png", MimeType: "image/png", Data: []byte("x")})
	if plain.IsVoiceClip || plain.WaveformData != nil {
		t.Errorf("plain upload = %+v", plain)
	}

	voice := newMercuryUpload(&mediaFile{
		Filename: "voice.m4a",
		MimeType: "audio/mp4",
		Data:     []byte("x"),
		Voice:    true,
		Waveform: []float64{0, 0.5, 1},
	})
	if !voice.IsVoiceClip {
		t.Error("IsVoiceClip = false, want true")
	}
	if voice.WaveformData == nil ||
		voice.WaveformData.SamplingFrequency != VoiceWaveformSamplingFrequency ||
		len(voice.WaveformData.Amplitudes) != 3 {
		t.Errorf("WaveformData = %+v", voice.WaveformData)
	}
}

func TestNewMediaSendResultVoice(t *testing.T) {
	file := &mediaFile{MimeType: "audio/mp4", Voice: true, Waveform: []float64{0.1, 0.2}}
	result := newMediaSendResult("thread-id", "otid-1", "attachment-id", file, slidetypes.SentMessage{})
	if !result.Voice || !result.Waveform {
		t.Errorf("result voice/waveform = %v/%v, want true/true", result.Voice, result.Waveform)
	}
}

func TestDownloadMediaPartRunsConcurrently(t *testing.T) {
	started := make(chan struct{}, 2)
	release := make(chan struct{})
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		started <- struct{}{}
		<-release
		w.Header().Set("Content-Type", "audio/mp4")
		_, _ = w.Write([]byte("audio-bytes"))
	}))
	defer server.Close()

	client := &Client{cache: newThreadCache()}
	loader := func(_ context.Context, _ string, messageID string) (*MessageView, error) {
		return &MessageView{
			ID: messageID,
			Media: []MediaView{
				{Type: "audio", URL: server.URL + "/" + messageID},
			},
		}, nil
	}

	dir := t.TempDir()
	var wg sync.WaitGroup
	errs := make(chan error, 2)
	for _, id := range []string{"m1", "m2"} {
		wg.Add(1)
		go func(messageID string) {
			defer wg.Done()
			dest := filepath.Join(dir, messageID+".m4a")
			_, err := client.downloadMediaPart(context.Background(), "t1", messageID, 0, dest, loader, nil)
			if err != nil {
				errs <- err
			}
		}(id)
	}

	for i := 0; i < 2; i++ {
		select {
		case <-started:
		case <-time.After(3 * time.Second):
			close(release)
			t.Fatal("concurrent media downloads were serialized")
		}
	}
	close(release)
	wg.Wait()
	close(errs)
	for err := range errs {
		t.Fatalf("downloadMediaPart: %v", err)
	}
}

func TestReadMediaFileNormalizesM4AVoiceMimeType(t *testing.T) {
	path := filepath.Join(t.TempDir(), "voice.m4a")
	// ISO BMFF ftyp box with the M4A brand; mimetype detects this as audio/x-m4a.
	data := []byte("\x00\x00\x00\x18ftypM4A \x00\x00\x00\x00M4A mp42isom")
	if err := os.WriteFile(path, data, 0o600); err != nil {
		t.Fatalf("write m4a: %v", err)
	}

	file, err := readMediaFile(path)
	if err != nil {
		t.Fatalf("readMediaFile: %v", err)
	}
	if file.MimeType != "audio/mp4" {
		t.Errorf("MimeType = %q, want audio/mp4", file.MimeType)
	}
}

func TestReadMediaFileWithOverrides(t *testing.T) {
	dir := t.TempDir()
	path := filepath.Join(dir, "12345.m4a")
	if err := os.WriteFile(path, []byte("fake-audio-payload"), 0o600); err != nil {
		t.Fatalf("write file: %v", err)
	}

	file, err := readMediaFileWithMetadata(path, "voice-note.m4a", "audio/mp4")
	if err != nil {
		t.Fatalf("readMediaFileWithMetadata: %v", err)
	}
	if file.Filename != "voice-note.m4a" {
		t.Errorf("Filename = %q, want %q", file.Filename, "voice-note.m4a")
	}
	if file.MimeType != "audio/mp4" {
		t.Errorf("MimeType = %q, want %q", file.MimeType, "audio/mp4")
	}
	if file.SizeBytes != int64(len("fake-audio-payload")) {
		t.Errorf("SizeBytes = %d, want %d", file.SizeBytes, len("fake-audio-payload"))
	}
}

func TestSendVoiceFileValidation(t *testing.T) {
	dir := t.TempDir()
	pngPath := filepath.Join(dir, "photo.png")
	if err := os.WriteFile(pngPath, encodeTestPNG(t), 0o600); err != nil {
		t.Fatalf("write png: %v", err)
	}

	client := &Client{inner: &instameow.Client{}}
	if _, err := client.SendVoiceFile(context.Background(), "123", pngPath, "photo.png", "image/png", "", "", ""); err == nil || !strings.Contains(err.Error(), "voice notes must be audio") {
		t.Errorf("image voice file error = %v", err)
	}
}
