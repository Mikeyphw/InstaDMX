package main

import (
	"context"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"io"
	"mime"
	"os"
	"os/signal"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"syscall"
	"text/tabwriter"
	"time"

	"github.com/rs/zerolog"
	"go.mau.fi/mautrix-meta/pkg/messagix/httpclient"

	"github.com/goldrift/instadm/go-core/igcore"
)

const usage = `igcli - Instagram DM protocol lab

Usage:
  igcli mailbox --cookies <path> [flags]
  igcli thread <thread-id> --cookies <path> [flags]
  igcli send <thread-id> "<text>" --cookies <path> [flags]
  igcli send-media <thread-id> <file> --cookies <path> [flags]
  igcli send-new <recipient-fbid> "<text>" --cookies <path> [flags]
  igcli search "<query>" --cookies <path> [flags]
  igcli edit <thread-id> <message-id> "<text>" --cookies <path> [flags]
  igcli unsend <thread-id> <message-id> --cookies <path> [flags]
  igcli mark-read <thread-id> --cookies <path> [flags]
  igcli react <thread-id> <message-id> <emoji> --cookies <path> [flags]
  igcli media <thread-id> <message-id> --cookies <path> [flags]
  igcli outbox list --path <outbox.json> [flags]
  igcli outbox retry --path <outbox.json> [--id <otid>] [flags]
  igcli outbox remove --path <outbox.json> --id <otid> [flags]
  igcli mute <thread-id> --cookies <path> [flags]
  igcli block <user-ig-id> --cookies <path> [flags]
  igcli pin <thread-id> --cookies <path> [flags]
  igcli delete-thread <thread-id> --cookies <path> [flags]
  igcli accept-request <thread-id> --cookies <path> [flags]
  igcli add-members <thread-id> <user-ig-id>... --cookies <path> [flags]
  igcli remove-member <thread-id> <user-ig-id> --cookies <path> [flags]
  igcli leave <thread-id> --cookies <path> [flags]
  igcli create-group <recipient-fbid> <recipient-fbid>... --cookies <path> [flags]
  igcli edit-title <thread-id> "<title>" --cookies <path> [flags]
  igcli edit-avatar <thread-id> <file> --cookies <path> [flags]
  igcli remove-avatar <thread-id> --cookies <path> [flags]
  igcli add-admins <thread-id> <user-ig-id>... --cookies <path> [flags]
  igcli remove-admins <thread-id> <user-ig-id>... --cookies <path> [flags]
  igcli typing <thread-id> --cookies <path> [flags]
  igcli notes --cookies <path> [flags]
  igcli note-create "<text>" --cookies <path> [flags]
  igcli note-delete <tray-item-id> --cookies <path> [flags]
  igcli watch --cookies <path> [flags]
  igcli help

Commands:
  mailbox       Validate the session and list DM threads (--folder, --limit, --after)
  thread        Fetch a thread and print its most recent messages
  send          Send a text message to an existing thread
  send-media    Upload and send a file to an existing thread
  send-new      Start a DM with a recipient FBID
  search        Find accounts by username or name
  edit          Edit one of your own text messages
  unsend        Remove one of your own messages for everyone
  mark-read     Mark a thread read up to the newest or a specific message
  react         Add or remove a reaction on a message
  media         List or download media attachments from a message
  outbox        List, retry, or remove pending sends
  mute          Mute or unmute a thread
  block         Block or unblock an account by IG user ID
  pin           Pin or unpin a thread
  delete-thread Delete a thread from your inbox
  add-members   Add one or more accounts (by IG user ID) to a group thread
  remove-member Remove a member (by IG user ID) from a group thread (requires admin)
  leave         Leave a group thread
  create-group  Create a group from 2-250 recipient FBIDs, with an optional title
  edit-title    Rename a group thread
  edit-avatar   Set a group photo from a local image file
  remove-avatar Remove a group photo
  add-admins    Grant group admin permissions (by IG user ID)
  remove-admins Remove group admin permissions (by IG user ID)
  typing        Signal typing in a thread over the socket
  notes         List the notes tray (your active note and other people's)
  note-create   Post a note; posting replaces your active note
  note-delete   Delete a tray item by ID (from notes or note-create output)
  watch         Connect to DGW and print realtime events until interrupted

Common flags:
  --cookies <path>        Cookie JSON file, or - to read from stdin
  --cookie-header <raw>   Raw "name=value; name=value" Cookie header
  --json                  Print normalized JSON instead of a table
  --log-level <level>     error, warn, info, debug (default: warn)
  --timeout <duration>    Network timeout (default: 90s); bootstrap timeout for watch

Thread flags:
  --limit <n>             Messages to fetch, 1-100 (default: 20)
  --after <cursor>        Load older messages after this cursor

Send flags:
  --reply-to <message-id>       Reply to a message ID
  --forwarded-from <long-id>    Mark as forwarded from this long thread ID
  --forwarded-own               Forwarded message was originally sent by you
  --otid <otid>                 Reuse a specific offline threading ID
  --retry <n>                   Retry transient failures with the same OTID (default: 0)
  --outbox <path>               Record pending sends and remove them on success

Send-media flags:
  --reply-to <message-id>       Reply to a message ID
  --forwarded-from <long-id>    Mark as forwarded from this long thread ID
  --forwarded-own               Forwarded message was originally sent by you
  --otid <otid>                 Reuse a specific offline threading ID
  --outbox <path>               Record pending sends and remove them on success
  --voice                       Upload the file as an Instagram voice note
  --waveform <json>             JSON array of voice amplitudes (0..1) for --voice

Send-new flags:
  --otid <otid>           Reuse a specific offline threading ID

Create-group flags:
  --title "<title>"       Name the new group after creation
  --otid <otid>           Reuse a specific offline threading ID

Edit flags:
  --otid <otid>           Reuse a specific offline threading ID

Mark-read flags:
  --message-id <id>       Mark read up to this message (default: newest message)

React flags:
  --remove                Remove the reaction instead of adding it

Media flags:
  --save <path>           Download the selected attachment to this file
  --part <n>              Attachment index to download, default 0

Outbox flags:
  --path <path>           Outbox JSON file
  --id <otid>             Only retry or remove this pending OTID

Mute flags:
  --seconds <n>           -1 forever, 0 unmute, positive seconds (default: -1)

Pin flags:
  --off                   Unpin instead of pin

Delete-thread flags:
  --spam                  Move future message requests from this sender to spam

Typing flags:
  --off                   Send "stopped typing" instead of "typing"

Watch flags:
  --duration <duration>   Stop after this duration (0 = until interrupted)
  --thread <thread-id>    Only print events for this thread
  --state <path>          Persist seq_id and reconnection state (0600) across restarts

Cookie input can also be supplied through IG_COOKIES (raw header or JSON).

Required cookies: sessionid, csrftoken, ds_user_id
Optional cookies: mid, ig_did, rur, shbid, shbts

Use the short thread ID from "igcli mailbox --json" (the "id" field) as <thread-id>.
For thread, send, send-media, send-new, search, edit, unsend, mark-read, react, media,
mute, pin, delete-thread, typing, create-group, edit-title, edit-avatar, remove-avatar,
add-admins, and remove-admins, put all flags before or after the positional arguments;
do not split them across both positions.
`

func main() {
	if err := run(os.Args[1:], os.Stdout, os.Stderr); err != nil {
		fmt.Fprintln(os.Stderr, "error:", err)
		os.Exit(1)
	}
}

func run(args []string, stdout, stderr io.Writer) error {
	if len(args) == 0 {
		fmt.Fprint(stderr, usage)
		return errors.New("no command specified")
	}

	switch args[0] {
	case "mailbox":
		return runMailbox(args[1:], stdout, stderr)
	case "thread":
		return runThread(args[1:], stdout, stderr)
	case "send":
		return runSend(args[1:], stdout, stderr)
	case "send-media":
		return runSendMedia(args[1:], stdout, stderr)
	case "send-new":
		return runSendNew(args[1:], stdout, stderr)
	case "search":
		return runSearch(args[1:], stdout, stderr)
	case "edit":
		return runEdit(args[1:], stdout, stderr)
	case "unsend":
		return runUnsend(args[1:], stdout, stderr)
	case "mark-read":
		return runMarkRead(args[1:], stdout, stderr)
	case "react":
		return runReact(args[1:], stdout, stderr)
	case "media":
		return runMedia(args[1:], stdout, stderr)
	case "outbox":
		return runOutbox(args[1:], stdout, stderr)
	case "mute":
		return runMute(args[1:], stdout, stderr)
	case "block":
		return runBlock(args[1:], stdout, stderr)
	case "pin":
		return runPin(args[1:], stdout, stderr)
	case "delete-thread":
		return runDeleteThread(args[1:], stdout, stderr)
	case "accept-request":
		return runAcceptRequest(args[1:], stdout, stderr)
	case "add-members":
		return runAddMembers(args[1:], stdout, stderr)
	case "remove-member":
		return runRemoveMember(args[1:], stdout, stderr)
	case "leave":
		return runLeave(args[1:], stdout, stderr)
	case "create-group":
		return runCreateGroup(args[1:], stdout, stderr)
	case "edit-title":
		return runEditTitle(args[1:], stdout, stderr)
	case "edit-avatar":
		return runEditAvatar(args[1:], stdout, stderr)
	case "remove-avatar":
		return runRemoveAvatar(args[1:], stdout, stderr)
	case "add-admins":
		return runAddAdmins(args[1:], stdout, stderr)
	case "remove-admins":
		return runRemoveAdmins(args[1:], stdout, stderr)
	case "typing":
		return runTyping(args[1:], stdout, stderr)
	case "notes":
		return runNotes(args[1:], stdout, stderr)
	case "note-create":
		return runCreateNote(args[1:], stdout, stderr)
	case "note-delete":
		return runDeleteNote(args[1:], stdout, stderr)
	case "watch":
		return runWatch(args[1:], stdout, stderr)
	case "help", "-h", "--help":
		fmt.Fprint(stdout, usage)
		return nil
	default:
		fmt.Fprint(stderr, usage)
		return fmt.Errorf("unknown command %q", args[0])
	}
}

type commonOptions struct {
	cookiesPath  string
	cookieHeader string
	jsonOutput   bool
	logLevel     string
	timeout      time.Duration
}

func addCommonFlags(flags *flag.FlagSet, options *commonOptions) {
	flags.StringVar(&options.cookiesPath, "cookies", "", "cookie JSON file, or - for stdin")
	flags.StringVar(&options.cookieHeader, "cookie-header", "", "raw Cookie header")
	flags.BoolVar(&options.jsonOutput, "json", false, "print normalized JSON")
	flags.StringVar(&options.logLevel, "log-level", "warn", "error, warn, info, or debug")
	flags.DurationVar(&options.timeout, "timeout", 90*time.Second, "network timeout")
}

func runMailbox(args []string, stdout, stderr io.Writer) error {
	flags := flag.NewFlagSet("mailbox", flag.ContinueOnError)
	flags.SetOutput(stderr)
	var options commonOptions
	addCommonFlags(flags, &options)
	limit := flags.Int("limit", 0, "cap the newest page to this many threads (0 = server page size)")
	after := flags.String("after", "", "load the older page after this cursor")
	folder := flags.String("folder", "", "folder to list: inbox, pending, or spam (default: inbox)")
	flags.Usage = func() {
		fmt.Fprint(stderr, usage)
	}

	if err := flags.Parse(args); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return nil
		}
		return err
	}
	if flags.NArg() > 0 {
		return fmt.Errorf("unexpected arguments: %s", strings.Join(flags.Args(), " "))
	}
	if *limit < 0 || *limit > 50 {
		return errors.New("--limit must be between 0 and 50")
	}

	client, err := newClient(options, stderr, nil)
	if err != nil {
		return err
	}
	defer client.Close()

	ctx, cancel := commandContext(options.timeout)
	defer cancel()

	selectedFolder := strings.TrimSpace(*folder)
	if selectedFolder != "" && !strings.EqualFold(selectedFolder, igcore.FolderInbox) {
		page, err := client.LoadFolderPage(ctx, selectedFolder, *after, *limit)
		if err != nil {
			return describeError(err)
		}
		if options.jsonOutput {
			return encodeJSON(stdout, page)
		}
		printMailboxPage(stdout, page)
		return nil
	}

	if strings.TrimSpace(*after) != "" {
		page, err := client.LoadMailboxPage(ctx, *after, *limit)
		if err != nil {
			return describeError(err)
		}
		if options.jsonOutput {
			return encodeJSON(stdout, page)
		}
		printMailboxPage(stdout, page)
		return nil
	}

	mailbox, err := client.LoadMailbox(ctx, *limit)
	if err != nil {
		return describeError(err)
	}

	if options.jsonOutput {
		return encodeJSON(stdout, mailbox)
	}
	printMailbox(stdout, mailbox)
	return nil
}

func runThread(args []string, stdout, stderr io.Writer) error {
	// Go's flag package stops parsing at the first non-flag argument. Accept
	// the natural "thread <id> --flags" form by moving the leading positional
	// to the end. Mixed order ("--limit 5 <id> --cookies ...") is not supported.
	if len(args) > 1 && !strings.HasPrefix(args[0], "-") {
		args = append(append([]string{}, args[1:]...), args[0])
	}

	flags := flag.NewFlagSet("thread", flag.ContinueOnError)
	flags.SetOutput(stderr)
	var options commonOptions
	addCommonFlags(flags, &options)
	limit := flags.Int("limit", 20, "recent messages to fetch (1-100)")
	after := flags.String("after", "", "load older messages after this cursor")
	flags.Usage = func() {
		fmt.Fprint(stderr, usage)
	}

	if err := flags.Parse(args); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return nil
		}
		return err
	}
	if flags.NArg() != 1 {
		return errors.New("usage: igcli thread <thread-id> --cookies <path>")
	}
	threadID := strings.TrimSpace(flags.Arg(0))
	if threadID == "" {
		return errors.New("thread ID is empty")
	}
	if *limit < 1 || *limit > 100 {
		return errors.New("--limit must be between 1 and 100")
	}

	client, err := newClient(options, stderr, nil)
	if err != nil {
		return err
	}
	defer client.Close()

	ctx, cancel := commandContext(options.timeout)
	defer cancel()

	if strings.TrimSpace(*after) != "" {
		page, err := client.LoadOlderMessages(ctx, threadID, *after, *limit)
		if err != nil {
			return describeError(err)
		}
		if options.jsonOutput {
			return encodeJSON(stdout, page)
		}
		printThreadPage(stdout, page)
		return nil
	}

	detail, err := client.LoadThread(ctx, threadID, *limit)
	if err != nil {
		return describeError(err)
	}

	if options.jsonOutput {
		return encodeJSON(stdout, detail)
	}
	printThread(stdout, detail)
	return nil
}

func runSend(args []string, stdout, stderr io.Writer) error {
	// Accept "send <id> <text> --flags" by moving the two leading positionals
	// after the flags. Go's flag package otherwise stops at <id>.
	if len(args) > 2 && !strings.HasPrefix(args[0], "-") && !strings.HasPrefix(args[1], "-") {
		args = append(append([]string{}, args[2:]...), args[0], args[1])
	}

	flags := flag.NewFlagSet("send", flag.ContinueOnError)
	flags.SetOutput(stderr)
	var options commonOptions
	addCommonFlags(flags, &options)
	replyTo := flags.String("reply-to", "", "message ID to reply to")
	forwardedFrom := flags.String("forwarded-from", "", "long thread ID the message is forwarded from")
	forwardedOwn := flags.Bool("forwarded-own", false, "forwarded message was originally sent by the viewer")
	otid := flags.String("otid", "", "reuse a specific offline threading ID")
	retries := flags.Int("retry", 0, "retry transient send failures with the same OTID")
	outbox := flags.String("outbox", "", "record pending sends and remove them on success")
	flags.Usage = func() {
		fmt.Fprint(stderr, usage)
	}

	if err := flags.Parse(args); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return nil
		}
		return err
	}
	if flags.NArg() != 2 {
		return errors.New(`usage: igcli send <thread-id> "<text>" --cookies <path>`)
	}

	threadID := strings.TrimSpace(flags.Arg(0))
	text := flags.Arg(1)
	if threadID == "" {
		return errors.New("thread ID is empty")
	}
	if strings.TrimSpace(text) == "" {
		return errors.New("text is required")
	}
	if length := len([]rune(text)); length > igcore.MaxTextLength {
		return fmt.Errorf("text is %d characters; the maximum is %d", length, igcore.MaxTextLength)
	}
	if *otid != "" {
		if _, err := strconv.ParseInt(*otid, 10, 64); err != nil {
			return errors.New("--otid must be a numeric offline threading ID")
		}
	}
	if *retries < 0 {
		return errors.New("--retry must be zero or greater")
	}

	otidValue := *otid
	if otidValue == "" {
		otidValue = igcore.NewOTID()
	}

	outboxFile := ""
	if strings.TrimSpace(*outbox) != "" {
		var err error
		outboxFile, err = outboxPath(*outbox)
		if err != nil {
			return err
		}
		if err := addOutboxRecord(outboxFile, outboxRecord{
			OTID:      otidValue,
			Kind:      "text",
			ThreadID:  threadID,
			Text:      text,
			ReplyTo:   strings.TrimSpace(*replyTo),
			CreatedAt: time.Now().UTC(),
		}); err != nil {
			return err
		}
	}

	client, err := newClient(options, stderr, nil)
	if err != nil {
		markOutboxFailed(outboxFile, otidValue, err)
		return err
	}
	defer client.Close()

	ctx, cancel := commandContext(options.timeout)
	defer cancel()

	var forward *igcore.ForwardInfo
	if src := strings.TrimSpace(*forwardedFrom); src != "" {
		forward = &igcore.ForwardInfo{SourceThreadID: src, FromOwnMessage: *forwardedOwn}
	}

	var result *igcore.SendResult
	for attempt := 0; ; attempt++ {
		result, err = client.SendTextForwarded(ctx, threadID, text, *replyTo, otidValue, nil, forward)
		if err == nil {
			break
		}
		if attempt >= *retries || httpclient.IsPermanentRequestError(err) {
			markOutboxFailed(outboxFile, otidValue, err)
			return fmt.Errorf("%w (otid %s)", describeError(err), otidValue)
		}

		delay := time.Duration(1<<min(attempt, 3)) * time.Second
		fmt.Fprintf(stderr, "send failed (attempt %d); retrying with otid %s in %s: %v\n", attempt+1, otidValue, delay, err)
		select {
		case <-ctx.Done():
			markOutboxFailed(outboxFile, otidValue, ctx.Err())
			return fmt.Errorf("%w (otid %s)", describeError(ctx.Err()), otidValue)
		case <-time.After(delay):
		}
	}

	if outboxFile != "" {
		if _, err := removeOutboxRecord(outboxFile, otidValue); err != nil {
			fmt.Fprintf(stderr, "warning: remove outbox record: %v\n", err)
		}
	}

	if options.jsonOutput {
		return encodeJSON(stdout, result)
	}
	printSendResult(stdout, result)
	return nil
}

func runSendMedia(args []string, stdout, stderr io.Writer) error {
	// Accept "send-media <id> <file> --flags" by moving the two leading
	// positionals after the flags.
	if len(args) > 2 && !strings.HasPrefix(args[0], "-") && !strings.HasPrefix(args[1], "-") {
		args = append(append([]string{}, args[2:]...), args[0], args[1])
	}

	flags := flag.NewFlagSet("send-media", flag.ContinueOnError)
	flags.SetOutput(stderr)
	var options commonOptions
	addCommonFlags(flags, &options)
	replyTo := flags.String("reply-to", "", "message ID to reply to")
	forwardedFrom := flags.String("forwarded-from", "", "long thread ID the message is forwarded from")
	forwardedOwn := flags.Bool("forwarded-own", false, "forwarded message was originally sent by the viewer")
	otid := flags.String("otid", "", "reuse a specific offline threading ID")
	outbox := flags.String("outbox", "", "record pending sends and remove them on success")
	voice := flags.Bool("voice", false, "upload the audio file as a voice note")
	waveform := flags.String("waveform", "", "JSON file with voice-note amplitudes (0..1)")
	flags.Usage = func() {
		fmt.Fprint(stderr, usage)
	}

	if err := flags.Parse(args); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return nil
		}
		return err
	}
	if flags.NArg() != 2 {
		return errors.New(`usage: igcli send-media <thread-id> <file> --cookies <path>`)
	}

	threadID := strings.TrimSpace(flags.Arg(0))
	filePath := strings.TrimSpace(flags.Arg(1))
	if threadID == "" {
		return errors.New("thread ID is empty")
	}
	if filePath == "" {
		return errors.New("file path is empty")
	}
	info, err := os.Stat(filePath)
	if err != nil {
		return fmt.Errorf("media file: %w", err)
	}
	if info.IsDir() {
		return errors.New("media path is a directory")
	}
	if *otid != "" {
		if _, err := strconv.ParseInt(*otid, 10, 64); err != nil {
			return errors.New("--otid must be a numeric offline threading ID")
		}
	}

	otidValue := *otid
	if otidValue == "" {
		otidValue = igcore.NewOTID()
	}

	waveformJSON := ""
	if strings.TrimSpace(*waveform) != "" {
		if !*voice {
			return errors.New("--waveform requires --voice")
		}
		data, err := os.ReadFile(*waveform)
		if err != nil {
			return fmt.Errorf("waveform file: %w", err)
		}
		waveformJSON = string(data)
	}

	outboxFile := ""
	if strings.TrimSpace(*outbox) != "" {
		absolutePath, err := filepath.Abs(filePath)
		if err != nil {
			return fmt.Errorf("resolve media path: %w", err)
		}
		outboxFile, err = outboxPath(*outbox)
		if err != nil {
			return err
		}
		if err := addOutboxRecord(outboxFile, outboxRecord{
			OTID:      otidValue,
			Kind:      "media",
			ThreadID:  threadID,
			ReplyTo:   strings.TrimSpace(*replyTo),
			FilePath:  absolutePath,
			Filename:  filepath.Base(absolutePath),
			Voice:     *voice,
			Waveform:  waveformJSON,
			SizeBytes: info.Size(),
			CreatedAt: time.Now().UTC(),
		}); err != nil {
			return err
		}
	}

	client, err := newClient(options, stderr, nil)
	if err != nil {
		markOutboxFailed(outboxFile, otidValue, err)
		return err
	}
	defer client.Close()

	ctx, cancel := commandContext(options.timeout)
	defer cancel()

	var forward *igcore.ForwardInfo
	if src := strings.TrimSpace(*forwardedFrom); src != "" {
		forward = &igcore.ForwardInfo{SourceThreadID: src, FromOwnMessage: *forwardedOwn}
	}

	result, err := sendMediaOrVoice(client, ctx, threadID, filePath, *replyTo, otidValue, *voice, waveformJSON, forward)
	if err != nil {
		markOutboxFailed(outboxFile, otidValue, err)
		return fmt.Errorf("%w (otid %s)", describeError(err), otidValue)
	}

	if outboxFile != "" {
		if _, err := removeOutboxRecord(outboxFile, otidValue); err != nil {
			fmt.Fprintf(stderr, "warning: remove outbox record: %v\n", err)
		}
	}

	if options.jsonOutput {
		return encodeJSON(stdout, result)
	}
	printMediaSendResult(stdout, result)
	return nil
}

func sendMediaOrVoice(
	client *igcore.Client,
	ctx context.Context,
	threadID, filePath, replyTo, otid string,
	voice bool,
	waveformJSON string,
	forward *igcore.ForwardInfo,
) (*igcore.MediaSendResult, error) {
	if !voice {
		return client.SendMediaForwarded(ctx, threadID, filePath, replyTo, otid, forward)
	}
	if waveformJSON == "" {
		return client.SendVoiceForwarded(ctx, threadID, filePath, replyTo, otid, forward)
	}
	mimeType := mime.TypeByExtension(strings.ToLower(filepath.Ext(filePath)))
	return client.SendVoiceFileForwarded(ctx, threadID, filePath, filepath.Base(filePath), mimeType, waveformJSON, replyTo, otid, forward)
}

func runSendNew(args []string, stdout, stderr io.Writer) error {
	// Accept "send-new <recipient> <text> --flags" by moving the two leading
	// positionals after the flags.
	if len(args) > 2 && !strings.HasPrefix(args[0], "-") && !strings.HasPrefix(args[1], "-") {
		args = append(append([]string{}, args[2:]...), args[0], args[1])
	}

	flags := flag.NewFlagSet("send-new", flag.ContinueOnError)
	flags.SetOutput(stderr)
	var options commonOptions
	addCommonFlags(flags, &options)
	otid := flags.String("otid", "", "reuse a specific offline threading ID")
	flags.Usage = func() {
		fmt.Fprint(stderr, usage)
	}

	if err := flags.Parse(args); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return nil
		}
		return err
	}
	if flags.NArg() != 2 {
		return errors.New(`usage: igcli send-new <recipient-fbid> "<text>" --cookies <path>`)
	}

	recipientFBID := strings.TrimSpace(flags.Arg(0))
	text := flags.Arg(1)
	if recipientFBID == "" {
		return errors.New("recipient FBID is empty")
	}
	if _, err := strconv.ParseInt(recipientFBID, 10, 64); err != nil {
		return errors.New("recipient FBID must be numeric")
	}
	if strings.TrimSpace(text) == "" {
		return errors.New("text is required")
	}
	if length := len([]rune(text)); length > igcore.MaxTextLength {
		return fmt.Errorf("text is %d characters; the maximum is %d", length, igcore.MaxTextLength)
	}
	if *otid != "" {
		if _, err := strconv.ParseInt(*otid, 10, 64); err != nil {
			return errors.New("--otid must be a numeric offline threading ID")
		}
	}

	otidValue := *otid
	if otidValue == "" {
		otidValue = igcore.NewOTID()
	}

	client, err := newClient(options, stderr, nil)
	if err != nil {
		return err
	}
	defer client.Close()

	ctx, cancel := commandContext(options.timeout)
	defer cancel()

	result, err := client.SendNewDM(ctx, recipientFBID, text, otidValue)
	if err != nil {
		return describeError(err)
	}
	if options.jsonOutput {
		return encodeJSON(stdout, result)
	}
	printNewDMResult(stdout, result)
	return nil
}

func runSearch(args []string, stdout, stderr io.Writer) error {
	// Accept "search <query> --flags" by moving the leading positional after
	// the flags.
	if len(args) > 1 && !strings.HasPrefix(args[0], "-") {
		args = append(append([]string{}, args[1:]...), args[0])
	}

	flags := flag.NewFlagSet("search", flag.ContinueOnError)
	flags.SetOutput(stderr)
	var options commonOptions
	addCommonFlags(flags, &options)
	flags.Usage = func() {
		fmt.Fprint(stderr, usage)
	}

	if err := flags.Parse(args); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return nil
		}
		return err
	}
	if flags.NArg() != 1 {
		return errors.New(`usage: igcli search "<query>" --cookies <path>`)
	}

	query := strings.TrimSpace(flags.Arg(0))
	if query == "" {
		return errors.New("search query is empty")
	}
	if length := len([]rune(query)); length > igcore.MaxSearchQueryLength {
		return fmt.Errorf("search query is %d characters; the maximum is %d", length, igcore.MaxSearchQueryLength)
	}

	client, err := newClient(options, stderr, nil)
	if err != nil {
		return err
	}
	defer client.Close()

	ctx, cancel := commandContext(options.timeout)
	defer cancel()

	result, err := client.SearchUsers(ctx, query)
	if err != nil {
		return describeError(err)
	}
	if options.jsonOutput {
		return encodeJSON(stdout, result)
	}
	printSearchResults(stdout, result)
	return nil
}

func runNotes(args []string, stdout, stderr io.Writer) error {
	flags := flag.NewFlagSet("notes", flag.ContinueOnError)
	flags.SetOutput(stderr)
	var options commonOptions
	addCommonFlags(flags, &options)
	flags.Usage = func() {
		fmt.Fprint(stderr, usage)
	}

	if err := flags.Parse(args); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return nil
		}
		return err
	}
	if flags.NArg() != 0 {
		return errors.New("usage: igcli notes --cookies <path>")
	}

	client, err := newClient(options, stderr, nil)
	if err != nil {
		return err
	}
	defer client.Close()

	ctx, cancel := commandContext(options.timeout)
	defer cancel()

	tray, err := client.GetNotesTray(ctx)
	if err != nil {
		return describeError(err)
	}
	if options.jsonOutput {
		return encodeJSON(stdout, tray)
	}
	printNotesTray(stdout, tray)
	return nil
}

func runCreateNote(args []string, stdout, stderr io.Writer) error {
	// Accept "note-create <text> --flags" by moving the leading positional
	// after the flags.
	if len(args) > 1 && !strings.HasPrefix(args[0], "-") {
		args = append(append([]string{}, args[1:]...), args[0])
	}

	flags := flag.NewFlagSet("note-create", flag.ContinueOnError)
	flags.SetOutput(stderr)
	var options commonOptions
	addCommonFlags(flags, &options)
	flags.Usage = func() {
		fmt.Fprint(stderr, usage)
	}

	if err := flags.Parse(args); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return nil
		}
		return err
	}
	if flags.NArg() != 1 {
		return errors.New(`usage: igcli note-create "<text>" --cookies <path>`)
	}

	client, err := newClient(options, stderr, nil)
	if err != nil {
		return err
	}
	defer client.Close()

	ctx, cancel := commandContext(options.timeout)
	defer cancel()

	note, err := client.CreateNote(ctx, flags.Arg(0))
	if err != nil {
		return describeError(err)
	}
	if options.jsonOutput {
		return encodeJSON(stdout, note)
	}
	printCreatedNote(stdout, note)
	return nil
}

func runDeleteNote(args []string, stdout, stderr io.Writer) error {
	if len(args) > 1 && !strings.HasPrefix(args[0], "-") {
		args = append(append([]string{}, args[1:]...), args[0])
	}

	flags := flag.NewFlagSet("note-delete", flag.ContinueOnError)
	flags.SetOutput(stderr)
	var options commonOptions
	addCommonFlags(flags, &options)
	flags.Usage = func() {
		fmt.Fprint(stderr, usage)
	}

	if err := flags.Parse(args); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return nil
		}
		return err
	}
	if flags.NArg() != 1 {
		return errors.New("usage: igcli note-delete <tray-item-id> --cookies <path>")
	}

	client, err := newClient(options, stderr, nil)
	if err != nil {
		return err
	}
	defer client.Close()

	ctx, cancel := commandContext(options.timeout)
	defer cancel()

	result, err := client.DeleteNote(ctx, flags.Arg(0))
	if err != nil {
		return describeError(err)
	}
	if options.jsonOutput {
		return encodeJSON(stdout, result)
	}
	printDeleteNoteResult(stdout, result)
	return nil
}

func printNotesTray(w io.Writer, tray *igcore.TrayView) {
	if len(tray.Items) == 0 {
		fmt.Fprintln(w, "Notes tray is empty")
		return
	}
	for _, item := range tray.Items {
		author := "-"
		if item.Author != nil && item.Author.Username != "" {
			author = "@" + item.Author.Username
		}
		fmt.Fprintf(w, "  %s [%s] %s: %s\n", valueOrDash(item.TrayItemID), valueOrDash(item.Type), author, valueOrDash(item.Text))
	}
}

func printCreatedNote(w io.Writer, note *igcore.NoteView) {
	fmt.Fprintln(w, "Note posted")
	fmt.Fprintf(w, "  tray item: %s\n", valueOrDash(note.TrayItemID))
	fmt.Fprintf(w, "  text: %s\n", valueOrDash(note.Text))
}

func printDeleteNoteResult(w io.Writer, result *igcore.DeleteNoteResult) {
	fmt.Fprintln(w, "Note deleted")
	fmt.Fprintf(w, "  tray item: %s\n", valueOrDash(result.TrayItemID))
}

func runEdit(args []string, stdout, stderr io.Writer) error {
	// Accept "edit <thread> <message> <text> --flags" by moving the three
	// leading positionals after the flags.
	if len(args) > 3 &&
		!strings.HasPrefix(args[0], "-") &&
		!strings.HasPrefix(args[1], "-") &&
		!strings.HasPrefix(args[2], "-") {
		args = append(append([]string{}, args[3:]...), args[0], args[1], args[2])
	}

	flags := flag.NewFlagSet("edit", flag.ContinueOnError)
	flags.SetOutput(stderr)
	var options commonOptions
	addCommonFlags(flags, &options)
	otid := flags.String("otid", "", "reuse a specific offline threading ID")
	flags.Usage = func() {
		fmt.Fprint(stderr, usage)
	}

	if err := flags.Parse(args); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return nil
		}
		return err
	}
	if flags.NArg() != 3 {
		return errors.New(`usage: igcli edit <thread-id> <message-id> "<text>" --cookies <path>`)
	}

	threadID := strings.TrimSpace(flags.Arg(0))
	messageID := strings.TrimSpace(flags.Arg(1))
	text := flags.Arg(2)
	if threadID == "" {
		return errors.New("thread ID is empty")
	}
	if messageID == "" {
		return errors.New("message ID is empty")
	}
	if strings.TrimSpace(text) == "" {
		return errors.New("text is required")
	}
	if length := len([]rune(text)); length > igcore.MaxTextLength {
		return fmt.Errorf("text is %d characters; the maximum is %d", length, igcore.MaxTextLength)
	}
	if *otid != "" {
		if _, err := strconv.ParseInt(*otid, 10, 64); err != nil {
			return errors.New("--otid must be a numeric offline threading ID")
		}
	}

	otidValue := *otid
	if otidValue == "" {
		otidValue = igcore.NewOTID()
	}

	client, err := newClient(options, stderr, nil)
	if err != nil {
		return err
	}
	defer client.Close()

	ctx, cancel := commandContext(options.timeout)
	defer cancel()

	result, err := client.EditText(ctx, threadID, messageID, text, otidValue)
	if err != nil {
		return describeError(err)
	}

	if options.jsonOutput {
		return encodeJSON(stdout, result)
	}
	printEditResult(stdout, result)
	return nil
}

func runUnsend(args []string, stdout, stderr io.Writer) error {
	// Accept "unsend <thread> <message> --flags" by moving the two leading
	// positionals after the flags.
	if len(args) > 2 && !strings.HasPrefix(args[0], "-") && !strings.HasPrefix(args[1], "-") {
		args = append(append([]string{}, args[2:]...), args[0], args[1])
	}

	flags := flag.NewFlagSet("unsend", flag.ContinueOnError)
	flags.SetOutput(stderr)
	var options commonOptions
	addCommonFlags(flags, &options)
	flags.Usage = func() {
		fmt.Fprint(stderr, usage)
	}

	if err := flags.Parse(args); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return nil
		}
		return err
	}
	if flags.NArg() != 2 {
		return errors.New("usage: igcli unsend <thread-id> <message-id> --cookies <path>")
	}

	threadID := strings.TrimSpace(flags.Arg(0))
	messageID := strings.TrimSpace(flags.Arg(1))
	if threadID == "" {
		return errors.New("thread ID is empty")
	}
	if messageID == "" {
		return errors.New("message ID is empty")
	}

	client, err := newClient(options, stderr, nil)
	if err != nil {
		return err
	}
	defer client.Close()

	ctx, cancel := commandContext(options.timeout)
	defer cancel()

	result, err := client.UnsendMessage(ctx, threadID, messageID)
	if err != nil {
		return describeError(err)
	}

	if options.jsonOutput {
		return encodeJSON(stdout, result)
	}
	printUnsendResult(stdout, result)
	return nil
}

func runMarkRead(args []string, stdout, stderr io.Writer) error {
	// Accept "mark-read <id> --flags" by moving the leading positional after
	// the flags.
	if len(args) > 1 && !strings.HasPrefix(args[0], "-") {
		args = append(append([]string{}, args[1:]...), args[0])
	}

	flags := flag.NewFlagSet("mark-read", flag.ContinueOnError)
	flags.SetOutput(stderr)
	var options commonOptions
	addCommonFlags(flags, &options)
	messageID := flags.String("message-id", "", "mark read up to this message ID")
	flags.Usage = func() {
		fmt.Fprint(stderr, usage)
	}

	if err := flags.Parse(args); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return nil
		}
		return err
	}
	if flags.NArg() != 1 {
		return errors.New("usage: igcli mark-read <thread-id> --cookies <path>")
	}

	threadID := strings.TrimSpace(flags.Arg(0))
	if threadID == "" {
		return errors.New("thread ID is empty")
	}

	client, err := newClient(options, stderr, nil)
	if err != nil {
		return err
	}
	defer client.Close()

	ctx, cancel := commandContext(options.timeout)
	defer cancel()

	result, err := client.MarkThreadRead(ctx, threadID, *messageID)
	if err != nil {
		return describeError(err)
	}

	if options.jsonOutput {
		return encodeJSON(stdout, result)
	}
	printMarkReadResult(stdout, result)
	return nil
}

func runReact(args []string, stdout, stderr io.Writer) error {
	// Accept "react <thread> <message> <emoji> --flags" by moving the three
	// leading positionals after the flags.
	if len(args) > 3 &&
		!strings.HasPrefix(args[0], "-") &&
		!strings.HasPrefix(args[1], "-") &&
		!strings.HasPrefix(args[2], "-") {
		args = append(append([]string{}, args[3:]...), args[0], args[1], args[2])
	}

	flags := flag.NewFlagSet("react", flag.ContinueOnError)
	flags.SetOutput(stderr)
	var options commonOptions
	addCommonFlags(flags, &options)
	remove := flags.Bool("remove", false, "remove the reaction instead of adding it")
	flags.Usage = func() {
		fmt.Fprint(stderr, usage)
	}

	if err := flags.Parse(args); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return nil
		}
		return err
	}
	if flags.NArg() != 3 {
		return errors.New(`usage: igcli react <thread-id> <message-id> <emoji> --cookies <path>`)
	}

	threadID := strings.TrimSpace(flags.Arg(0))
	messageID := strings.TrimSpace(flags.Arg(1))
	emoji := strings.TrimSpace(flags.Arg(2))
	if threadID == "" {
		return errors.New("thread ID is empty")
	}
	if messageID == "" {
		return errors.New("message ID is empty")
	}
	if emoji == "" {
		return errors.New("emoji is empty")
	}

	client, err := newClient(options, stderr, nil)
	if err != nil {
		return err
	}
	defer client.Close()

	ctx, cancel := commandContext(options.timeout)
	defer cancel()

	result, err := client.SendReaction(ctx, threadID, messageID, emoji, *remove)
	if err != nil {
		return describeError(err)
	}

	if options.jsonOutput {
		return encodeJSON(stdout, result)
	}
	printReactionResult(stdout, result)
	return nil
}

func runMedia(args []string, stdout, stderr io.Writer) error {
	// Accept "media <thread> <message> --flags" by moving the two leading
	// positionals after the flags.
	if len(args) > 2 && !strings.HasPrefix(args[0], "-") && !strings.HasPrefix(args[1], "-") {
		args = append(append([]string{}, args[2:]...), args[0], args[1])
	}

	flags := flag.NewFlagSet("media", flag.ContinueOnError)
	flags.SetOutput(stderr)
	var options commonOptions
	addCommonFlags(flags, &options)
	save := flags.String("save", "", "download the selected attachment to this file")
	part := flags.Int("part", 0, "attachment index to download")
	flags.Usage = func() {
		fmt.Fprint(stderr, usage)
	}

	if err := flags.Parse(args); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return nil
		}
		return err
	}
	if flags.NArg() != 2 {
		return errors.New("usage: igcli media <thread-id> <message-id> --cookies <path>")
	}

	threadID := strings.TrimSpace(flags.Arg(0))
	messageID := strings.TrimSpace(flags.Arg(1))
	if threadID == "" {
		return errors.New("thread ID is empty")
	}
	if messageID == "" {
		return errors.New("message ID is empty")
	}
	if *part < 0 {
		return errors.New("--part must be zero or greater")
	}
	if *save != "" {
		if info, err := os.Stat(*save); err == nil && info.IsDir() {
			return errors.New("--save must be a file path, not a directory")
		}
	}

	client, err := newClient(options, stderr, nil)
	if err != nil {
		return err
	}
	defer client.Close()

	ctx, cancel := commandContext(options.timeout)
	defer cancel()

	if strings.TrimSpace(*save) == "" {
		message, err := client.LoadMessage(ctx, threadID, messageID)
		if err != nil {
			return describeError(err)
		}
		if len(message.Media) == 0 {
			return errors.New("message has no downloadable media")
		}
		if options.jsonOutput {
			return encodeJSON(stdout, mediaListView{
				ProtocolVersion: igcore.ProtocolVersion,
				ThreadID:        threadID,
				Message:         *message,
			})
		}
		printMediaList(stdout, threadID, message)
		return nil
	}

	result, err := client.DownloadMediaPart(ctx, threadID, messageID, *part, *save)
	if err != nil {
		return describeError(err)
	}
	if options.jsonOutput {
		return encodeJSON(stdout, result)
	}
	printDownloadResult(stdout, result)
	return nil
}

func runBlock(args []string, stdout, stderr io.Writer) error {
	if len(args) > 1 && !strings.HasPrefix(args[0], "-") {
		args = append(append([]string{}, args[1:]...), args[0])
	}

	flags := flag.NewFlagSet("block", flag.ContinueOnError)
	flags.SetOutput(stderr)
	var options commonOptions
	addCommonFlags(flags, &options)
	unblock := flags.Bool("unblock", false, "unblock instead of block")
	flags.Usage = func() {
		fmt.Fprint(stderr, usage)
	}

	if err := flags.Parse(args); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return nil
		}
		return err
	}
	if flags.NArg() != 1 {
		return errors.New("usage: igcli block <user-ig-id> --cookies <path> [--unblock]")
	}
	igid := strings.TrimSpace(flags.Arg(0))
	if igid == "" {
		return errors.New("target IG ID is required")
	}

	client, err := newClient(options, stderr, nil)
	if err != nil {
		return err
	}
	defer client.Close()

	ctx, cancel := commandContext(options.timeout)
	defer cancel()

	result, err := client.SetUserBlocked(ctx, igid, !*unblock)
	if err != nil {
		return describeError(err)
	}
	if options.jsonOutput {
		return encodeJSON(stdout, result)
	}
	printBlockResult(stdout, result)
	return nil
}

func runMute(args []string, stdout, stderr io.Writer) error {
	if len(args) > 1 && !strings.HasPrefix(args[0], "-") {
		args = append(append([]string{}, args[1:]...), args[0])
	}

	flags := flag.NewFlagSet("mute", flag.ContinueOnError)
	flags.SetOutput(stderr)
	var options commonOptions
	addCommonFlags(flags, &options)
	seconds := flags.Int("seconds", -1, "mute duration: -1 forever, 0 unmute, positive seconds")
	flags.Usage = func() {
		fmt.Fprint(stderr, usage)
	}

	if err := flags.Parse(args); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return nil
		}
		return err
	}
	if flags.NArg() != 1 {
		return errors.New("usage: igcli mute <thread-id> --cookies <path>")
	}
	threadID := strings.TrimSpace(flags.Arg(0))
	if threadID == "" {
		return errors.New("thread ID is empty")
	}
	if *seconds < -1 {
		return errors.New("--seconds must be -1, 0, or a positive number")
	}

	client, err := newClient(options, stderr, nil)
	if err != nil {
		return err
	}
	defer client.Close()

	ctx, cancel := commandContext(options.timeout)
	defer cancel()

	result, err := client.SetMuted(ctx, threadID, *seconds)
	if err != nil {
		return describeError(err)
	}
	if options.jsonOutput {
		return encodeJSON(stdout, result)
	}
	printMuteResult(stdout, result)
	return nil
}

func runPin(args []string, stdout, stderr io.Writer) error {
	if len(args) > 1 && !strings.HasPrefix(args[0], "-") {
		args = append(append([]string{}, args[1:]...), args[0])
	}

	flags := flag.NewFlagSet("pin", flag.ContinueOnError)
	flags.SetOutput(stderr)
	var options commonOptions
	addCommonFlags(flags, &options)
	off := flags.Bool("off", false, "unpin instead of pin")
	flags.Usage = func() {
		fmt.Fprint(stderr, usage)
	}

	if err := flags.Parse(args); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return nil
		}
		return err
	}
	if flags.NArg() != 1 {
		return errors.New("usage: igcli pin <thread-id> --cookies <path>")
	}
	threadID := strings.TrimSpace(flags.Arg(0))
	if threadID == "" {
		return errors.New("thread ID is empty")
	}

	client, err := newClient(options, stderr, nil)
	if err != nil {
		return err
	}
	defer client.Close()

	ctx, cancel := commandContext(options.timeout)
	defer cancel()

	result, err := client.SetPinned(ctx, threadID, !*off)
	if err != nil {
		return describeError(err)
	}
	if options.jsonOutput {
		return encodeJSON(stdout, result)
	}
	printPinResult(stdout, result)
	return nil
}

func runAddMembers(args []string, stdout, stderr io.Writer) error {
	args = moveFlagsFirst(args)

	flags := flag.NewFlagSet("add-members", flag.ContinueOnError)
	flags.SetOutput(stderr)
	var options commonOptions
	addCommonFlags(flags, &options)
	flags.Usage = func() {
		fmt.Fprint(stderr, usage)
	}

	if err := flags.Parse(args); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return nil
		}
		return err
	}
	if flags.NArg() < 2 {
		return errors.New("usage: igcli add-members <thread-id> <user-ig-id>... --cookies <path>")
	}
	threadID := strings.TrimSpace(flags.Arg(0))
	if threadID == "" {
		return errors.New("thread ID is empty")
	}
	userIGIDs := flags.Args()[1:]

	client, err := newClient(options, stderr, nil)
	if err != nil {
		return err
	}
	defer client.Close()

	ctx, cancel := commandContext(options.timeout)
	defer cancel()

	result, err := client.AddMembers(ctx, threadID, userIGIDs)
	if err != nil {
		return describeError(err)
	}
	if options.jsonOutput {
		return encodeJSON(stdout, result)
	}
	fmt.Fprintf(stdout, "added %d member(s) to %s\n", len(result.AddedUserIGIDs), result.ThreadID)
	return nil
}

func runRemoveMember(args []string, stdout, stderr io.Writer) error {
	args = moveFlagsFirst(args)

	flags := flag.NewFlagSet("remove-member", flag.ContinueOnError)
	flags.SetOutput(stderr)
	var options commonOptions
	addCommonFlags(flags, &options)
	flags.Usage = func() {
		fmt.Fprint(stderr, usage)
	}

	if err := flags.Parse(args); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return nil
		}
		return err
	}
	if flags.NArg() != 2 {
		return errors.New("usage: igcli remove-member <thread-id> <user-ig-id> --cookies <path>")
	}
	threadID := strings.TrimSpace(flags.Arg(0))
	userIGID := strings.TrimSpace(flags.Arg(1))
	if threadID == "" {
		return errors.New("thread ID is empty")
	}
	if userIGID == "" {
		return errors.New("user IG ID is empty")
	}

	client, err := newClient(options, stderr, nil)
	if err != nil {
		return err
	}
	defer client.Close()

	ctx, cancel := commandContext(options.timeout)
	defer cancel()

	result, err := client.RemoveMember(ctx, threadID, userIGID)
	if err != nil {
		return describeError(err)
	}
	if options.jsonOutput {
		return encodeJSON(stdout, result)
	}
	fmt.Fprintf(stdout, "removed %s from %s\n", result.RemovedUserIGID, result.ThreadID)
	return nil
}

func runLeave(args []string, stdout, stderr io.Writer) error {
	if len(args) > 1 && !strings.HasPrefix(args[0], "-") {
		args = append(append([]string{}, args[1:]...), args[0])
	}

	flags := flag.NewFlagSet("leave", flag.ContinueOnError)
	flags.SetOutput(stderr)
	var options commonOptions
	addCommonFlags(flags, &options)
	flags.Usage = func() {
		fmt.Fprint(stderr, usage)
	}

	if err := flags.Parse(args); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return nil
		}
		return err
	}
	if flags.NArg() != 1 {
		return errors.New("usage: igcli leave <thread-id> --cookies <path>")
	}
	threadID := strings.TrimSpace(flags.Arg(0))
	if threadID == "" {
		return errors.New("thread ID is empty")
	}

	client, err := newClient(options, stderr, nil)
	if err != nil {
		return err
	}
	defer client.Close()

	ctx, cancel := commandContext(options.timeout)
	defer cancel()

	result, err := client.LeaveGroup(ctx, threadID)
	if err != nil {
		return describeError(err)
	}
	if options.jsonOutput {
		return encodeJSON(stdout, result)
	}
	fmt.Fprintf(stdout, "left %s\n", result.ThreadID)
	return nil
}

func runDeleteThread(args []string, stdout, stderr io.Writer) error {
	if len(args) > 1 && !strings.HasPrefix(args[0], "-") {
		args = append(append([]string{}, args[1:]...), args[0])
	}

	flags := flag.NewFlagSet("delete-thread", flag.ContinueOnError)
	flags.SetOutput(stderr)
	var options commonOptions
	addCommonFlags(flags, &options)
	markAsSpam := flags.Bool("spam", false, "move future message requests from this sender to spam")
	flags.Usage = func() {
		fmt.Fprint(stderr, usage)
	}

	if err := flags.Parse(args); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return nil
		}
		return err
	}
	if flags.NArg() != 1 {
		return errors.New("usage: igcli delete-thread <thread-id> [--spam] --cookies <path>")
	}
	threadID := strings.TrimSpace(flags.Arg(0))
	if threadID == "" {
		return errors.New("thread ID is empty")
	}

	client, err := newClient(options, stderr, nil)
	if err != nil {
		return err
	}
	defer client.Close()

	ctx, cancel := commandContext(options.timeout)
	defer cancel()

	result, err := client.DeleteThread(ctx, threadID, *markAsSpam)
	if err != nil {
		return describeError(err)
	}
	if options.jsonOutput {
		return encodeJSON(stdout, result)
	}
	fmt.Fprintf(stdout, "deleted %s\n", result.ThreadID)
	return nil
}

func runAcceptRequest(args []string, stdout, stderr io.Writer) error {
	if len(args) > 1 && !strings.HasPrefix(args[0], "-") {
		args = append(append([]string{}, args[1:]...), args[0])
	}

	flags := flag.NewFlagSet("accept-request", flag.ContinueOnError)
	flags.SetOutput(stderr)
	var options commonOptions
	addCommonFlags(flags, &options)
	flags.Usage = func() {
		fmt.Fprint(stderr, usage)
	}

	if err := flags.Parse(args); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return nil
		}
		return err
	}
	if flags.NArg() != 1 {
		return errors.New("usage: igcli accept-request <thread-id> --cookies <path>")
	}
	threadID := strings.TrimSpace(flags.Arg(0))
	if threadID == "" {
		return errors.New("thread ID is empty")
	}

	client, err := newClient(options, stderr, nil)
	if err != nil {
		return err
	}
	defer client.Close()

	ctx, cancel := commandContext(options.timeout)
	defer cancel()

	result, err := client.AcceptMessageRequest(ctx, threadID)
	if err != nil {
		return describeError(err)
	}
	if options.jsonOutput {
		return encodeJSON(stdout, result)
	}
	fmt.Fprintf(stdout, "accepted %s (%s)\n", result.ThreadID, valueOrDash(result.SystemFolder))
	return nil
}

func runCreateGroup(args []string, stdout, stderr io.Writer) error {
	args = moveFlagsFirst(args)

	flags := flag.NewFlagSet("create-group", flag.ContinueOnError)
	flags.SetOutput(stderr)
	var options commonOptions
	addCommonFlags(flags, &options)
	title := flags.String("title", "", "name the new group after creation")
	otid := flags.String("otid", "", "reuse a specific offline threading ID")
	flags.Usage = func() {
		fmt.Fprint(stderr, usage)
	}

	if err := flags.Parse(args); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return nil
		}
		return err
	}
	if flags.NArg() == 0 {
		return errors.New("usage: igcli create-group <recipient-fbid> <recipient-fbid>... --cookies <path>")
	}
	if flags.NArg() < igcore.MinGroupRecipients {
		return fmt.Errorf("at least %d recipients are required", igcore.MinGroupRecipients)
	}
	if *otid != "" {
		if _, err := strconv.ParseInt(*otid, 10, 64); err != nil {
			return errors.New("--otid must be a numeric offline threading ID")
		}
	}
	titleValue := strings.TrimSpace(*title)
	if *title != "" && titleValue == "" {
		return errors.New("title is required")
	}
	recipientFBIDs := flags.Args()
	otidValue := *otid
	if otidValue == "" {
		otidValue = igcore.NewOTID()
	}

	client, err := newClient(options, stderr, nil)
	if err != nil {
		return err
	}
	defer client.Close()

	ctx, cancel := commandContext(options.timeout)
	defer cancel()

	result, err := client.CreateGroup(ctx, recipientFBIDs, titleValue, otidValue)
	if err != nil {
		return describeError(err)
	}
	if options.jsonOutput {
		return encodeJSON(stdout, result)
	}
	printCreateGroupResult(stdout, result)
	return nil
}

func runEditTitle(args []string, stdout, stderr io.Writer) error {
	args = moveFlagsFirst(args)

	flags := flag.NewFlagSet("edit-title", flag.ContinueOnError)
	flags.SetOutput(stderr)
	var options commonOptions
	addCommonFlags(flags, &options)
	flags.Usage = func() {
		fmt.Fprint(stderr, usage)
	}

	if err := flags.Parse(args); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return nil
		}
		return err
	}
	if flags.NArg() != 2 {
		return errors.New(`usage: igcli edit-title <thread-id> "<title>" --cookies <path>`)
	}
	threadID := strings.TrimSpace(flags.Arg(0))
	title := strings.TrimSpace(flags.Arg(1))
	if threadID == "" {
		return errors.New("thread ID is empty")
	}
	if title == "" {
		return errors.New("title is required")
	}

	client, err := newClient(options, stderr, nil)
	if err != nil {
		return err
	}
	defer client.Close()

	ctx, cancel := commandContext(options.timeout)
	defer cancel()

	result, err := client.EditGroupTitle(ctx, threadID, title)
	if err != nil {
		return describeError(err)
	}
	if options.jsonOutput {
		return encodeJSON(stdout, result)
	}
	printEditGroupTitleResult(stdout, result)
	return nil
}

func runEditAvatar(args []string, stdout, stderr io.Writer) error {
	args = moveFlagsFirst(args)

	flags := flag.NewFlagSet("edit-avatar", flag.ContinueOnError)
	flags.SetOutput(stderr)
	var options commonOptions
	addCommonFlags(flags, &options)
	flags.Usage = func() {
		fmt.Fprint(stderr, usage)
	}

	if err := flags.Parse(args); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return nil
		}
		return err
	}
	if flags.NArg() != 2 {
		return errors.New("usage: igcli edit-avatar <thread-id> <file> --cookies <path>")
	}
	threadID := strings.TrimSpace(flags.Arg(0))
	if threadID == "" {
		return errors.New("thread ID is empty")
	}
	avatar, err := os.ReadFile(flags.Arg(1))
	if err != nil {
		return fmt.Errorf("avatar file: %w", err)
	}

	client, err := newClient(options, stderr, nil)
	if err != nil {
		return err
	}
	defer client.Close()

	ctx, cancel := commandContext(options.timeout)
	defer cancel()

	result, err := client.EditGroupAvatar(ctx, threadID, avatar)
	if err != nil {
		return describeError(err)
	}
	if options.jsonOutput {
		return encodeJSON(stdout, result)
	}
	printEditGroupAvatarResult(stdout, result)
	return nil
}

func runRemoveAvatar(args []string, stdout, stderr io.Writer) error {
	args = moveFlagsFirst(args)

	flags := flag.NewFlagSet("remove-avatar", flag.ContinueOnError)
	flags.SetOutput(stderr)
	var options commonOptions
	addCommonFlags(flags, &options)
	flags.Usage = func() {
		fmt.Fprint(stderr, usage)
	}

	if err := flags.Parse(args); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return nil
		}
		return err
	}
	if flags.NArg() != 1 {
		return errors.New("usage: igcli remove-avatar <thread-id> --cookies <path>")
	}
	threadID := strings.TrimSpace(flags.Arg(0))
	if threadID == "" {
		return errors.New("thread ID is empty")
	}

	client, err := newClient(options, stderr, nil)
	if err != nil {
		return err
	}
	defer client.Close()

	ctx, cancel := commandContext(options.timeout)
	defer cancel()

	result, err := client.RemoveGroupAvatar(ctx, threadID)
	if err != nil {
		return describeError(err)
	}
	if options.jsonOutput {
		return encodeJSON(stdout, result)
	}
	printRemoveGroupAvatarResult(stdout, result)
	return nil
}

func runAddAdmins(args []string, stdout, stderr io.Writer) error {
	args = moveFlagsFirst(args)

	flags := flag.NewFlagSet("add-admins", flag.ContinueOnError)
	flags.SetOutput(stderr)
	var options commonOptions
	addCommonFlags(flags, &options)
	flags.Usage = func() {
		fmt.Fprint(stderr, usage)
	}

	if err := flags.Parse(args); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return nil
		}
		return err
	}
	if flags.NArg() < 2 {
		return errors.New("usage: igcli add-admins <thread-id> <user-ig-id>... --cookies <path>")
	}
	threadID := strings.TrimSpace(flags.Arg(0))
	if threadID == "" {
		return errors.New("thread ID is empty")
	}

	client, err := newClient(options, stderr, nil)
	if err != nil {
		return err
	}
	defer client.Close()

	ctx, cancel := commandContext(options.timeout)
	defer cancel()

	result, err := client.AddAdmins(ctx, threadID, flags.Args()[1:])
	if err != nil {
		return describeError(err)
	}
	if options.jsonOutput {
		return encodeJSON(stdout, result)
	}
	printAddAdminsResult(stdout, result)
	return nil
}

func runRemoveAdmins(args []string, stdout, stderr io.Writer) error {
	args = moveFlagsFirst(args)

	flags := flag.NewFlagSet("remove-admins", flag.ContinueOnError)
	flags.SetOutput(stderr)
	var options commonOptions
	addCommonFlags(flags, &options)
	flags.Usage = func() {
		fmt.Fprint(stderr, usage)
	}

	if err := flags.Parse(args); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return nil
		}
		return err
	}
	if flags.NArg() < 2 {
		return errors.New("usage: igcli remove-admins <thread-id> <user-ig-id>... --cookies <path>")
	}
	threadID := strings.TrimSpace(flags.Arg(0))
	if threadID == "" {
		return errors.New("thread ID is empty")
	}

	client, err := newClient(options, stderr, nil)
	if err != nil {
		return err
	}
	defer client.Close()

	ctx, cancel := commandContext(options.timeout)
	defer cancel()

	result, err := client.RemoveAdmins(ctx, threadID, flags.Args()[1:])
	if err != nil {
		return describeError(err)
	}
	if options.jsonOutput {
		return encodeJSON(stdout, result)
	}
	printRemoveAdminsResult(stdout, result)
	return nil
}

func moveFlagsFirst(args []string) []string {
	var flagArgs, posArgs []string
	for i := 0; i < len(args); i++ {
		arg := args[i]
		if strings.HasPrefix(arg, "-") {
			flagArgs = append(flagArgs, arg)
			if !strings.Contains(arg, "=") && arg != "--json" && arg != "-h" && arg != "--help" && i+1 < len(args) {
				i++
				flagArgs = append(flagArgs, args[i])
			}
		} else {
			posArgs = append(posArgs, arg)
		}
	}
	return append(flagArgs, posArgs...)
}

func runTyping(args []string, stdout, stderr io.Writer) error {
	if len(args) > 1 && !strings.HasPrefix(args[0], "-") {
		args = append(append([]string{}, args[1:]...), args[0])
	}

	flags := flag.NewFlagSet("typing", flag.ContinueOnError)
	flags.SetOutput(stderr)
	var options commonOptions
	addCommonFlags(flags, &options)
	off := flags.Bool("off", false, "send stopped typing instead of typing")
	flags.Usage = func() {
		fmt.Fprint(stderr, usage)
	}

	if err := flags.Parse(args); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return nil
		}
		return err
	}
	if flags.NArg() != 1 {
		return errors.New("usage: igcli typing <thread-id> --cookies <path>")
	}
	threadID := strings.TrimSpace(flags.Arg(0))
	if threadID == "" {
		return errors.New("thread ID is empty")
	}

	client, err := newClient(options, stderr, nil)
	if err != nil {
		return err
	}
	defer client.Close()

	ctx, cancel := commandContext(options.timeout)
	defer cancel()

	if err := client.SetTypingOnce(ctx, threadID, !*off); err != nil {
		return describeError(err)
	}
	result := &igcore.TypingResult{
		ProtocolVersion: igcore.ProtocolVersion,
		ThreadID:        threadID,
		Typing:          !*off,
	}
	if options.jsonOutput {
		return encodeJSON(stdout, result)
	}
	printTypingResult(stdout, result)
	return nil
}

func runWatch(args []string, stdout, stderr io.Writer) error {
	flags := flag.NewFlagSet("watch", flag.ContinueOnError)
	flags.SetOutput(stderr)
	var options commonOptions
	addCommonFlags(flags, &options)
	duration := flags.Duration("duration", 0, "stop after this duration (0 = until interrupted)")
	threadFilter := flags.String("thread", "", "only print events for this thread")
	statePath := flags.String("state", "", "persist realtime sync state in this JSON file (0600)")
	flags.Usage = func() {
		fmt.Fprint(stderr, usage)
	}

	if err := flags.Parse(args); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return nil
		}
		return err
	}
	if flags.NArg() > 0 {
		return fmt.Errorf("unexpected arguments: %s", strings.Join(flags.Args(), " "))
	}

	printer := &eventPrinter{
		out:          stdout,
		threadFilter: strings.TrimSpace(*threadFilter),
		jsonOutput:   options.jsonOutput,
	}

	resolvedStatePath := strings.TrimSpace(*statePath)
	var client *igcore.Client
	var stateMu sync.Mutex
	persistState := func() {
		if resolvedStatePath == "" || client == nil {
			return
		}
		data, err := client.ExportSyncState()
		if err != nil {
			return
		}
		stateMu.Lock()
		defer stateMu.Unlock()
		if err := writeSyncStateFile(resolvedStatePath, data); err != nil {
			fmt.Fprintf(stderr, "warning: save sync state: %v\n", err)
		}
	}
	clearState := func() {
		if resolvedStatePath == "" {
			return
		}
		stateMu.Lock()
		defer stateMu.Unlock()
		if err := os.Remove(resolvedStatePath); err != nil && !errors.Is(err, os.ErrNotExist) {
			fmt.Fprintf(stderr, "warning: clear sync state: %v\n", err)
		}
	}

	client, err := newClient(options, stderr, func(event igcore.Event) {
		switch event.Type {
		case "sync.state", "seq_id":
			persistState()
		case "resnapshot":
			clearState()
		}
		printer.print(event)
	})
	if err != nil {
		return err
	}
	defer client.Close()

	stateLoaded := false
	if resolvedStatePath != "" {
		if data, readErr := os.ReadFile(resolvedStatePath); readErr == nil {
			if loadErr := client.LoadSyncState(data); loadErr != nil {
				fmt.Fprintf(stderr, "warning: ignoring saved sync state: %v\n", loadErr)
				clearState()
			} else {
				stateLoaded = true
			}
		} else if !errors.Is(readErr, os.ErrNotExist) {
			fmt.Fprintf(stderr, "warning: read sync state: %v\n", readErr)
		}
	}

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	if !stateLoaded {
		bootstrapCtx, cancelBootstrap := context.WithTimeout(ctx, options.timeout)
		err = client.Bootstrap(bootstrapCtx)
		cancelBootstrap()
		if err != nil {
			return describeError(err)
		}
	}

	watchCtx := ctx
	if *duration > 0 {
		var cancel context.CancelFunc
		watchCtx, cancel = context.WithTimeout(ctx, *duration)
		defer cancel()
	}

	err = client.Watch(watchCtx)
	persistState()
	if errors.Is(err, context.Canceled) || errors.Is(err, context.DeadlineExceeded) {
		return nil
	}
	if err != nil {
		return describeError(err)
	}
	return nil
}

func writeSyncStateFile(path string, data []byte) error {
	dir := filepath.Dir(path)
	if dir != "" && dir != "." {
		if err := os.MkdirAll(dir, 0o700); err != nil {
			return err
		}
	}
	tmp := path + ".tmp"
	if err := os.WriteFile(tmp, data, 0o600); err != nil {
		return err
	}
	if err := os.Chmod(tmp, 0o600); err != nil {
		_ = os.Remove(tmp)
		return err
	}
	if err := os.Rename(tmp, path); err != nil {
		_ = os.Remove(tmp)
		return err
	}
	return nil
}

func newClient(options commonOptions, stderr io.Writer, onEvent func(igcore.Event)) (*igcore.Client, error) {
	rawCookies, err := loadCookieInput(options.cookiesPath, options.cookieHeader)
	if err != nil {
		return nil, err
	}
	warnIfCookieFileIsReadable(options.cookiesPath, stderr)

	cs, err := igcore.ParseCookies(rawCookies)
	if err != nil {
		return nil, err
	}

	level, err := parseLogLevel(options.logLevel)
	if err != nil {
		return nil, err
	}

	return igcore.New(cs, igcore.Options{
		LogLevel:  level,
		LogOutput: stderr,
		OnEvent:   onEvent,
	})
}

func commandContext(timeout time.Duration) (context.Context, context.CancelFunc) {
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	ctx, cancel := context.WithTimeout(ctx, timeout)
	return ctx, func() {
		cancel()
		stop()
	}
}

func encodeJSON(w io.Writer, value any) error {
	encoder := json.NewEncoder(w)
	encoder.SetIndent("", "  ")
	return encoder.Encode(value)
}

func loadCookieInput(cookiesPath, cookieHeader string) ([]byte, error) {
	sources := 0
	if cookiesPath != "" {
		sources++
	}
	if cookieHeader != "" {
		sources++
	}
	if sources > 1 {
		return nil, errors.New("use only one of --cookies and --cookie-header")
	}

	if cookieHeader != "" {
		return []byte(cookieHeader), nil
	}

	if cookiesPath == "" {
		if env := strings.TrimSpace(os.Getenv("IG_COOKIES")); env != "" {
			return []byte(env), nil
		}
		return nil, errors.New("no cookie input: use --cookies, --cookie-header, or IG_COOKIES")
	}

	if cookiesPath == "-" {
		data, err := io.ReadAll(os.Stdin)
		if err != nil {
			return nil, fmt.Errorf("read cookies from stdin: %w", err)
		}
		return data, nil
	}

	data, err := os.ReadFile(cookiesPath)
	if err != nil {
		return nil, fmt.Errorf("read cookies file: %w", err)
	}
	return data, nil
}

func warnIfCookieFileIsReadable(path string, stderr io.Writer) {
	if path == "" || path == "-" {
		return
	}
	info, err := os.Stat(path)
	if err != nil {
		return
	}
	if info.Mode().Perm()&0o077 != 0 {
		fmt.Fprintf(stderr, "warning: %s is readable by other users; run: chmod 600 %s\n", path, path)
	}
}

func parseLogLevel(raw string) (zerolog.Level, error) {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case "error":
		return zerolog.ErrorLevel, nil
	case "warn", "warning":
		return zerolog.WarnLevel, nil
	case "info":
		return zerolog.InfoLevel, nil
	case "debug":
		return zerolog.DebugLevel, nil
	default:
		return zerolog.NoLevel, fmt.Errorf("invalid log level %q (use error, warn, info, or debug)", raw)
	}
}

func describeError(err error) error {
	redirect := httpclient.GetErrorRedirectURL(err)
	withRedirect := func(message string) error {
		if redirect != "" {
			return fmt.Errorf("%s (redirected to %s): %w", message, redirect, err)
		}
		return fmt.Errorf("%s: %w", message, err)
	}

	switch {
	case errors.Is(err, httpclient.ErrRateLimited):
		return withRedirect("Instagram rate limited this request; wait before retrying")
	case errors.Is(err, httpclient.ErrTokenInvalidated):
		return withRedirect("Instagram session is invalid or expired; export fresh cookies and try again")
	case errors.Is(err, httpclient.ErrChallengeRequired):
		return withRedirect("Instagram requires a challenge; complete it in the Instagram app or browser, then export fresh cookies")
	case errors.Is(err, httpclient.ErrCheckpointRequired):
		return withRedirect("Instagram requires a checkpoint; complete it in the Instagram app or browser, then export fresh cookies")
	case errors.Is(err, httpclient.ErrConsentRequired):
		return withRedirect("Instagram requires a consent step; complete it in the Instagram app or browser, then export fresh cookies")
	case errors.Is(err, httpclient.ErrAccountSuspended):
		return withRedirect("the Instagram account is suspended")
	case errors.Is(err, context.DeadlineExceeded):
		return errors.New("request timed out; check the network or raise --timeout")
	case errors.Is(err, context.Canceled):
		return errors.New("request canceled")
	default:
		return err
	}
}

func printMailbox(w io.Writer, mailbox *igcore.MailboxView) {
	viewer := mailbox.Viewer
	identity := viewer.Name
	if viewer.Username != "" {
		if identity != "" {
			identity += " (@" + viewer.Username + ")"
		} else {
			identity = "@" + viewer.Username
		}
	}
	if identity == "" {
		identity = "(unknown)"
	}

	fmt.Fprintf(w, "Logged in as %s\n", identity)
	fmt.Fprintf(w, "IG ID: %s   FBID: %d\n", valueOrDash(viewer.IGID), viewer.FBID)
	fmt.Fprintf(w, "seq_id: %d\n", mailbox.SeqID)
	fmt.Fprintf(w, "threads: %d", len(mailbox.Threads))
	if mailbox.HasNextPage {
		fmt.Fprint(w, " (more available)")
	}
	fmt.Fprintln(w)
	fmt.Fprintln(w)

	printThreadTable(w, mailbox.Threads)

	fmt.Fprintln(w)
	fmt.Fprintln(w, "Tip: use --json for full thread IDs and participant details.")
}

func printThread(w io.Writer, detail *igcore.ThreadDetailView) {
	thread := detail.Thread
	fmt.Fprintf(w, "Thread: %s\n", valueOrDash(thread.Title))
	fmt.Fprintf(
		w,
		"ID: %s   Thread FBID: %s   Folder: %s   Subtype: %s\n",
		valueOrDash(thread.ID),
		valueOrDash(thread.ThreadFBID),
		valueOrDash(firstNonEmpty(thread.Folder, thread.SystemFolder)),
		valueOrDash(thread.Subtype),
	)
	if len(thread.Participants) > 0 {
		names := make([]string, 0, len(thread.Participants))
		for _, participant := range thread.Participants {
			name := firstNonEmpty(participant.Nickname, participant.Name, participant.Username)
			if name == "" {
				name = fmt.Sprintf("fbid:%d", participant.FBID)
			}
			names = append(names, name)
		}
		fmt.Fprintf(w, "Participants: %s\n", strings.Join(names, ", "))
	}
	if len(detail.ReadReceipts) > 0 {
		receipts := make([]string, 0, len(detail.ReadReceipts))
		for _, receipt := range detail.ReadReceipts {
			receipts = append(receipts, fmt.Sprintf(
				"%d@%s",
				receipt.ParticipantFBID,
				formatTimestamp(receipt.WatermarkMS),
			))
		}
		fmt.Fprintf(w, "Read receipts: %s\n", strings.Join(receipts, ", "))
	}
	fmt.Fprintf(w, "Messages: %d", len(detail.Messages))
	if detail.HasMoreOlder {
		fmt.Fprint(w, " (older messages available)")
	}
	fmt.Fprintln(w)
	fmt.Fprintln(w)

	if len(detail.Messages) == 0 {
		fmt.Fprintln(w, "No messages returned.")
		return
	}

	printMessageTable(w, detail.Messages)

	fmt.Fprintln(w)
	fmt.Fprintln(w, "Tip: use --json for message IDs and full metadata. Message text is sensitive.")
}

func printThreadTable(w io.Writer, threads []igcore.ThreadView) {
	table := tabwriter.NewWriter(w, 0, 4, 2, ' ', 0)
	fmt.Fprintln(table, "ID\tTHREAD FBID\tTITLE\tLAST ACTIVITY\tFOLDER\tFLAGS")
	for _, thread := range threads {
		fmt.Fprintf(
			table,
			"%s\t%s\t%s\t%s\t%s\t%s\n",
			valueOrDash(thread.ID),
			valueOrDash(thread.ThreadFBID),
			truncate(thread.Title, 48),
			formatTimestamp(thread.LastActivityMS),
			valueOrDash(firstNonEmpty(thread.Folder, thread.SystemFolder)),
			threadFlags(thread),
		)
	}
	_ = table.Flush()
}

// printMailboxPage prints one older inbox page: the same thread table as the
// newest page, without the viewer header it does not carry.
func printMailboxPage(w io.Writer, page *igcore.MailboxPageView) {
	fmt.Fprintf(w, "Threads: %d", len(page.Threads))
	if page.HasNextPage {
		fmt.Fprint(w, " (more available)")
	}
	fmt.Fprintln(w)
	fmt.Fprintln(w)

	printThreadTable(w, page.Threads)

	fmt.Fprintln(w)
	if page.EndCursor != "" {
		fmt.Fprintf(w, "Next cursor: %s\n", page.EndCursor)
	}
}

func printThreadPage(w io.Writer, page *igcore.ThreadPageView) {
	fmt.Fprintf(w, "Thread: %s (older page)\n", valueOrDash(page.ThreadID))
	fmt.Fprintf(w, "Messages: %d", len(page.Messages))
	if page.HasMoreOlder {
		fmt.Fprint(w, " (older messages available)")
	}
	fmt.Fprintln(w)
	fmt.Fprintln(w)

	if len(page.Messages) == 0 {
		fmt.Fprintln(w, "No messages returned.")
		return
	}

	printMessageTable(w, page.Messages)

	fmt.Fprintln(w)
	if page.OldestCursor != "" {
		fmt.Fprintf(w, "Next cursor: %s\n", page.OldestCursor)
	}
	fmt.Fprintln(w, "Tip: use --json for message IDs and full metadata. Message text is sensitive.")
}

func printMessageTable(w io.Writer, messages []igcore.MessageView) {
	table := tabwriter.NewWriter(w, 0, 4, 2, ' ', 0)
	fmt.Fprintln(table, "TIME\tFROM\tTYPE\tTEXT")
	for _, message := range messages {
		fmt.Fprintf(
			table,
			"%s\t%s\t%s\t%s\n",
			formatMessageTimestamp(message.TimestampMS),
			senderLabel(message),
			valueOrDash(message.Kind),
			truncate(singleLine(displayMessageText(message)), 100),
		)
	}
	_ = table.Flush()
}

func printSendResult(w io.Writer, result *igcore.SendResult) {
	fmt.Fprintln(w, "Sent message")
	fmt.Fprintf(w, "  thread: %s\n", valueOrDash(result.ThreadID))
	fmt.Fprintf(w, "  message id: %s\n", valueOrDash(firstNonEmpty(result.MessageID, result.ID)))
	if result.ID != "" && result.ID != result.MessageID {
		fmt.Fprintf(w, "  id: %s\n", result.ID)
	}
	fmt.Fprintf(w, "  otid: %s\n", valueOrDash(result.OfflineThreadingID))
	fmt.Fprintf(w, "  timestamp: %s\n", formatMessageTimestamp(result.TimestampMS))
	fmt.Fprintf(w, "  text: %s\n", truncate(singleLine(result.Text), 100))
}

func printNewDMResult(w io.Writer, result *igcore.NewDMResult) {
	fmt.Fprintln(w, "Sent new DM")
	fmt.Fprintf(w, "  recipient: %s\n", valueOrDash(result.RecipientFBID))
	fmt.Fprintf(w, "  thread: %s\n", valueOrDash(result.ThreadID))
	if result.ThreadTitle != "" {
		fmt.Fprintf(w, "  thread title: %s\n", result.ThreadTitle)
	}
	fmt.Fprintf(w, "  message id: %s\n", valueOrDash(firstNonEmpty(result.MessageID, result.ID)))
	if result.ID != "" && result.ID != result.MessageID {
		fmt.Fprintf(w, "  id: %s\n", result.ID)
	}
	fmt.Fprintf(w, "  otid: %s\n", valueOrDash(result.OfflineThreadingID))
	fmt.Fprintf(w, "  timestamp: %s\n", formatMessageTimestamp(result.TimestampMS))
	fmt.Fprintf(w, "  text: %s\n", truncate(singleLine(result.Text), 100))
	if result.ThreadID == "" {
		fmt.Fprintln(w, "  note: thread ID was not resolved; run mailbox to refresh")
	}
}

func printCreateGroupResult(w io.Writer, result *igcore.CreateGroupResult) {
	fmt.Fprintln(w, "Created group")
	fmt.Fprintf(w, "  thread: %s\n", valueOrDash(result.ThreadID))
	if result.ThreadFBID != "" && result.ThreadFBID != result.ThreadID {
		fmt.Fprintf(w, "  thread fbid: %s\n", result.ThreadFBID)
	}
	if result.ThreadTitle != "" {
		fmt.Fprintf(w, "  title: %s\n", result.ThreadTitle)
	}
	if len(result.RecipientFBIDs) > 0 {
		fmt.Fprintf(w, "  recipients: %s\n", strings.Join(result.RecipientFBIDs, ", "))
	}
	if len(result.Participants) > 0 {
		fmt.Fprintf(w, "  participants: %d\n", len(result.Participants))
	}
	fmt.Fprintf(w, "  otid: %s\n", valueOrDash(result.OfflineThreadingID))
	if result.TitleError != "" {
		fmt.Fprintf(w, "  title update failed: %s\n", singleLine(result.TitleError))
	} else if result.ThreadTitle == "" && len(result.Participants) == 0 {
		// A mailbox hit fills Participants; an unnamed group can still resolve.
		fmt.Fprintln(w, "  note: the new thread did not appear in the inbox yet; run mailbox to refresh")
	}
}

func printEditGroupTitleResult(w io.Writer, result *igcore.EditGroupTitleResult) {
	fmt.Fprintln(w, "Group title updated")
	fmt.Fprintf(w, "  thread: %s\n", valueOrDash(result.ThreadID))
	fmt.Fprintf(w, "  title: %s\n", valueOrDash(result.Title))
}

func printEditGroupAvatarResult(w io.Writer, result *igcore.EditGroupAvatarResult) {
	fmt.Fprintln(w, "Group avatar updated")
	fmt.Fprintf(w, "  thread: %s\n", valueOrDash(result.ThreadID))
}

func printRemoveGroupAvatarResult(w io.Writer, result *igcore.RemoveGroupAvatarResult) {
	fmt.Fprintln(w, "Group avatar removed")
	fmt.Fprintf(w, "  thread: %s\n", valueOrDash(result.ThreadID))
}

func printAddAdminsResult(w io.Writer, result *igcore.AddAdminsResult) {
	fmt.Fprintln(w, "Admins added")
	fmt.Fprintf(w, "  thread: %s\n", valueOrDash(result.ThreadID))
	fmt.Fprintf(w, "  added: %s\n", valueOrDash(strings.Join(result.AddedUserIGIDs, ", ")))
	if len(result.AdminUserIDs) > 0 {
		fmt.Fprintf(w, "  admins: %s\n", strings.Join(result.AdminUserIDs, ", "))
	}
}

func printRemoveAdminsResult(w io.Writer, result *igcore.RemoveAdminsResult) {
	fmt.Fprintln(w, "Admins removed")
	fmt.Fprintf(w, "  thread: %s\n", valueOrDash(result.ThreadID))
	fmt.Fprintf(w, "  removed: %s\n", valueOrDash(strings.Join(result.RemovedUserIGIDs, ", ")))
	if len(result.AdminUserIDs) > 0 {
		fmt.Fprintf(w, "  admins: %s\n", strings.Join(result.AdminUserIDs, ", "))
	}
}

func printSearchResults(w io.Writer, result *igcore.SearchView) {
	fmt.Fprintf(w, "Found %d account(s) for %q\n", len(result.Users), result.Query)
	for _, user := range result.Users {
		name := user.Name
		if user.IsVerified {
			name += " (verified)"
		}
		fmt.Fprintf(w, "  @%s  %s\n", valueOrDash(user.Username), truncate(name, 60))
		fmt.Fprintf(w, "    fbid: %d  ig id: %s\n", user.FBID, valueOrDash(user.IGID))
	}
}

func printBlockResult(w io.Writer, result *igcore.BlockResult) {
	fmt.Fprintln(w, "Account block status updated")
	fmt.Fprintf(w, "  ig id: %s\n", valueOrDash(result.IGID))
	fmt.Fprintf(w, "  blocked: %t\n", result.Blocked)
}

func printMuteResult(w io.Writer, result *igcore.MuteResult) {
	fmt.Fprintln(w, "Thread mute updated")
	fmt.Fprintf(w, "  thread: %s\n", valueOrDash(result.ThreadID))
	fmt.Fprintf(w, "  muted: %t\n", result.IsMuted)
	fmt.Fprintf(w, "  seconds: %d\n", result.MuteSeconds)
	muteUntil := "-"
	if result.IsMuted {
		switch {
		case result.MuteUntilMS > 0:
			muteUntil = formatMessageTimestamp(result.MuteUntilMS)
		case result.MuteUntilMS == -1:
			muteUntil = "permanent"
		}
	}
	fmt.Fprintf(w, "  mute until: %s\n", muteUntil)
	fmt.Fprintf(w, "  otid: %s\n", valueOrDash(result.OfflineThreadingID))
}

func printPinResult(w io.Writer, result *igcore.PinResult) {
	fmt.Fprintln(w, "Thread pin updated")
	fmt.Fprintf(w, "  thread: %s\n", valueOrDash(result.ThreadID))
	fmt.Fprintf(w, "  pinned: %t\n", result.Pinned)
}

func printTypingResult(w io.Writer, result *igcore.TypingResult) {
	fmt.Fprintln(w, "Typing signal sent")
	fmt.Fprintf(w, "  thread: %s\n", valueOrDash(result.ThreadID))
	fmt.Fprintf(w, "  typing: %t\n", result.Typing)
}

func printUnsendResult(w io.Writer, result *igcore.UnsendResult) {
	fmt.Fprintln(w, "Unsent message")
	fmt.Fprintf(w, "  thread: %s\n", valueOrDash(result.ThreadID))
	fmt.Fprintf(w, "  long thread: %s\n", valueOrDash(result.LongThreadID))
	fmt.Fprintf(w, "  message: %s\n", valueOrDash(result.MessageID))
	fmt.Fprintf(w, "  unsent: %t\n", result.Unsent)
}

func printEditResult(w io.Writer, result *igcore.EditResult) {
	fmt.Fprintln(w, "Edited message")
	fmt.Fprintf(w, "  thread: %s\n", valueOrDash(result.ThreadID))
	fmt.Fprintf(w, "  message: %s\n", valueOrDash(result.MessageID))
	fmt.Fprintf(w, "  otid: %s\n", valueOrDash(result.OfflineThreadingID))
	fmt.Fprintf(w, "  timestamp: %s\n", formatMessageTimestamp(result.TimestampMS))
	fmt.Fprintf(w, "  text: %s\n", truncate(singleLine(result.Text), 100))
}

type mediaListView struct {
	ProtocolVersion string             `json:"protocol_version"`
	ThreadID        string             `json:"thread_id"`
	Message         igcore.MessageView `json:"message"`
}

func printMediaList(w io.Writer, threadID string, message *igcore.MessageView) {
	fmt.Fprintf(w, "Thread: %s   Message: %s   Kind: %s   Media: %d\n",
		valueOrDash(threadID),
		valueOrDash(message.ID),
		valueOrDash(message.Kind),
		len(message.Media),
	)
	downloadable := false
	hasLink := false
	hasViewOnce := false
	for index, media := range message.Media {
		fmt.Fprintf(w, "\n#%d  %s", index, valueOrDash(media.Type))
		if media.ViewOnce {
			fmt.Fprintf(w, "  view-once (%s)", valueOrDash(media.ViewMode))
		}
		if media.Width > 0 || media.Height > 0 {
			fmt.Fprintf(w, "  %dx%d", media.Width, media.Height)
		}
		if media.DurationMS > 0 {
			fmt.Fprintf(w, "  %d ms", media.DurationMS)
		}
		fmt.Fprintln(w)
		if media.ViewOnce {
			hasViewOnce = true
			fmt.Fprintln(w, "    can only be viewed in the Instagram app; not downloadable")
			continue
		}
		if media.Type == "link" {
			hasLink = true
			fmt.Fprintf(w, "    link: %s\n", truncate(media.URL, 180))
			if media.PreviewURL != "" {
				fmt.Fprintf(w, "    preview: %s\n", truncate(media.PreviewURL, 180))
			}
			continue
		}
		downloadable = true
		if media.AttachmentFBID != "" {
			fmt.Fprintf(w, "    fbid: %s\n", media.AttachmentFBID)
		}
		if media.TargetID != "" {
			fmt.Fprintf(w, "    media id: %s\n", media.TargetID)
		}
		if media.Shortcode != "" {
			fmt.Fprintf(w, "    shortcode: %s\n", media.Shortcode)
		}
		if media.URL != "" {
			fmt.Fprintf(w, "    url: %s\n", truncate(media.URL, 180))
		}
		if media.PreviewURL != "" {
			fmt.Fprintf(w, "    preview: %s\n", truncate(media.PreviewURL, 180))
		}
	}
	fmt.Fprintln(w)
	if downloadable {
		fmt.Fprintln(w, "Tip: use --save <path> --part <n> to download. Attachment URLs are sensitive and expire.")
	}
	if hasLink {
		fmt.Fprintln(w, "Link attachments open in a browser; they are not downloadable media.")
	}
	if hasViewOnce {
		fmt.Fprintln(w, "View-once attachments can only be opened in the Instagram app.")
	}
}

func printDownloadResult(w io.Writer, result *igcore.DownloadResult) {
	fmt.Fprintln(w, "Downloaded media")
	if result.ThreadID != "" {
		fmt.Fprintf(w, "  thread: %s\n", result.ThreadID)
	}
	if result.MessageID != "" {
		fmt.Fprintf(w, "  message: %s\n", result.MessageID)
	}
	if result.MediaID != "" {
		fmt.Fprintf(w, "  media id: %s\n", result.MediaID)
	}
	if result.Shortcode != "" {
		fmt.Fprintf(w, "  shortcode: %s\n", result.Shortcode)
	}
	fmt.Fprintf(w, "  part: %d (%s)\n", result.PartIndex, valueOrDash(result.Type))
	if result.AttachmentFBID != "" {
		fmt.Fprintf(w, "  attachment: %s\n", result.AttachmentFBID)
	}
	fmt.Fprintf(w, "  file: %s\n", valueOrDash(result.Path))
	fmt.Fprintf(w, "  mime: %s\n", valueOrDash(result.MimeType))
	fmt.Fprintf(w, "  size: %d bytes\n", result.SizeBytes)
}

func printMediaSendResult(w io.Writer, result *igcore.MediaSendResult) {
	fmt.Fprintln(w, "Sent media")
	fmt.Fprintf(w, "  thread: %s\n", valueOrDash(result.ThreadID))
	fmt.Fprintf(w, "  message id: %s\n", valueOrDash(firstNonEmpty(result.MessageID, result.ID)))
	if result.ID != "" && result.ID != result.MessageID {
		fmt.Fprintf(w, "  id: %s\n", result.ID)
	}
	fmt.Fprintf(w, "  attachment: %s\n", valueOrDash(result.AttachmentFBID))
	fmt.Fprintf(w, "  file: %s (%s, %d bytes)\n", truncate(result.Filename, 80), valueOrDash(result.MimeType), result.SizeBytes)
	fmt.Fprintf(w, "  otid: %s\n", valueOrDash(result.OfflineThreadingID))
	fmt.Fprintf(w, "  timestamp: %s\n", formatMessageTimestamp(result.TimestampMS))
}

func printMarkReadResult(w io.Writer, result *igcore.MarkReadResult) {
	fmt.Fprintln(w, "Marked read")
	fmt.Fprintf(w, "  thread: %s\n", valueOrDash(result.ThreadID))
	fmt.Fprintf(w, "  long thread: %s\n", valueOrDash(result.LongThreadID))
	fmt.Fprintf(w, "  message: %s\n", valueOrDash(result.MessageID))
	fmt.Fprintf(w, "  timestamp: %s\n", formatMessageTimestamp(result.TimestampMS))
	fmt.Fprintf(w, "  validated: %t\n", result.Validated)
}

func printReactionResult(w io.Writer, result *igcore.ReactionResult) {
	action := "added"
	if result.Removed {
		action = "removed"
	}
	fmt.Fprintf(w, "Reaction %s\n", action)
	fmt.Fprintf(w, "  thread: %s\n", valueOrDash(result.ThreadID))
	fmt.Fprintf(w, "  message: %s\n", valueOrDash(result.MessageID))
	fmt.Fprintf(w, "  emoji: %s\n", valueOrDash(result.Emoji))
	if result.TimestampMS != 0 {
		fmt.Fprintf(w, "  timestamp: %s\n", formatMessageTimestamp(result.TimestampMS))
	}
}

type eventPrinter struct {
	mu           sync.Mutex
	out          io.Writer
	threadFilter string
	jsonOutput   bool
}

func (p *eventPrinter) print(event igcore.Event) {
	if p.threadFilter != "" &&
		event.ThreadID != "" && event.ThreadID != p.threadFilter &&
		event.LongThreadID != p.threadFilter {
		return
	}

	if p.jsonOutput {
		data, err := json.Marshal(event)
		if err != nil {
			return
		}
		p.mu.Lock()
		defer p.mu.Unlock()
		fmt.Fprintln(p.out, string(data))
		return
	}

	line := formatEvent(event)
	if line == "" {
		return
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	fmt.Fprintln(p.out, line)
}

func formatEvent(event igcore.Event) string {
	timestamp := formatMessageTimestamp(eventTimestamp(event))
	thread := ""
	if threadID := firstNonEmpty(event.ThreadID, event.LongThreadID); threadID != "" {
		thread = "[" + threadID + "]"
	}

	switch event.Type {
	case "connected":
		return fmt.Sprintf("%s connected (seq_id=%d)", timestamp, event.SeqID)
	case "disconnected":
		return fmt.Sprintf("%s disconnected: %s (failures=%d)", timestamp, truncate(singleLine(event.Error), 200), event.FailureCount)
	case "resnapshot":
		return fmt.Sprintf("%s resnapshot required; reconnecting", timestamp)
	case "auth.error":
		return fmt.Sprintf("%s auth error: %s", timestamp, truncate(singleLine(event.Error), 200))
	case "seq_id", "sync.state":
		return ""
	case "message.new", "message.admin":
		if event.Message == nil {
			return fmt.Sprintf("%s %s %s (no message payload)", timestamp, thread, event.Type)
		}
		return fmt.Sprintf(
			"%s %s %s: %s [%s]",
			timestamp,
			thread,
			senderLabel(*event.Message),
			truncate(singleLine(displayMessageText(*event.Message)), 120),
			event.Message.Kind,
		)
	case "message.edit":
		if event.Message == nil {
			return fmt.Sprintf("%s %s edited message", timestamp, thread)
		}
		return fmt.Sprintf("%s %s edited %s: %s", timestamp, thread, valueOrDash(event.Message.ID), truncate(singleLine(event.Message.Text), 120))
	case "message.delete":
		if event.Message == nil {
			return fmt.Sprintf("%s %s deleted message", timestamp, thread)
		}
		return fmt.Sprintf("%s %s deleted %s", timestamp, thread, valueOrDash(event.Message.ID))
	case "reaction.add", "reaction.remove":
		action := "added"
		if event.Type == "reaction.remove" {
			action = "removed"
		}
		messageID := ""
		if event.Message != nil {
			messageID = event.Message.ID
		}
		return fmt.Sprintf("%s %s reaction %s %s on %s", timestamp, thread, action, valueOrDash(event.Reaction), valueOrDash(messageID))
	case "mark.read", "mark.unread", "read.receipt":
		if event.Type == "read.receipt" && event.ParticipantFBID != 0 {
			return fmt.Sprintf(
				"%s %s %s participant=%d",
				timestamp,
				thread,
				event.Type,
				event.ParticipantFBID,
			)
		}
		return fmt.Sprintf("%s %s %s", timestamp, thread, event.Type)
	case "typing":
		state := "stopped typing"
		if event.ActivityStatus != 0 {
			state = "typing"
		}
		return fmt.Sprintf("%s %s %s participant=%d", timestamp, thread, state, event.ParticipantIGID)
	case "thread.name":
		return fmt.Sprintf("%s %s renamed thread: %s", timestamp, thread, truncate(singleLine(valueOrDash(event.ThreadTitle)), 120))
	case "thread.image":
		if event.ThreadImageURL == "" {
			return fmt.Sprintf("%s %s removed the thread image", timestamp, thread)
		}
		return fmt.Sprintf("%s %s updated thread image: %s", timestamp, thread, truncate(singleLine(event.ThreadImageURL), 200))
	case "thread.delete":
		return fmt.Sprintf("%s %s deleted thread", timestamp, thread)
	case "thread.folder":
		return fmt.Sprintf("%s %s moved to %s", timestamp, thread, valueOrDash(firstNonEmpty(event.Folder, event.IGInboxFolder)))
	case "unknown", "delta":
		return fmt.Sprintf("%s %s %s", timestamp, thread, valueOrDash(firstNonEmpty(event.RawType, event.Type)))
	default:
		return fmt.Sprintf("%s %s %s", timestamp, thread, valueOrDash(event.Type))
	}
}

func eventTimestamp(event igcore.Event) int64 {
	if event.TimestampMS != 0 {
		return event.TimestampMS
	}
	if event.Message != nil && event.Message.TimestampMS != 0 {
		return event.Message.TimestampMS
	}
	return time.Now().UnixMilli()
}

func senderLabel(message igcore.MessageView) string {
	if message.IsFromViewer {
		return "me"
	}
	if message.SenderName != "" {
		return truncate(message.SenderName, 24)
	}
	if message.SenderFBID != 0 {
		return fmt.Sprintf("fbid:%d", message.SenderFBID)
	}
	return "unknown"
}

func displayMessageText(message igcore.MessageView) string {
	if message.Text != "" {
		return message.Text
	}
	if message.MediaCount > 0 {
		return fmt.Sprintf("[%s x%d]", message.Kind, message.MediaCount)
	}
	if message.Kind == "unknown" && message.ContentType != "" {
		return "[" + message.ContentType + "]"
	}
	if message.Kind != "" && message.Kind != "text" {
		return "[" + message.Kind + "]"
	}
	return "(empty)"
}

func singleLine(value string) string {
	return strings.NewReplacer("\r\n", " ", "\n", " ", "\r", " ", "\t", " ").Replace(value)
}

func valueOrDash(value string) string {
	if value == "" {
		return "-"
	}
	return value
}

func firstNonEmpty(values ...string) string {
	for _, value := range values {
		if value != "" {
			return value
		}
	}
	return ""
}

func formatTimestamp(milliseconds int64) string {
	if milliseconds == 0 {
		return "-"
	}
	return time.UnixMilli(milliseconds).Local().Format("2006-01-02 15:04")
}

func formatMessageTimestamp(milliseconds int64) string {
	if milliseconds == 0 {
		return "-"
	}
	return time.UnixMilli(milliseconds).Local().Format("2006-01-02 15:04:05")
}

func truncate(value string, limit int) string {
	runes := []rune(value)
	if len(runes) <= limit {
		return value
	}
	if limit <= 1 {
		return string(runes[:limit])
	}
	return string(runes[:limit-1]) + "…"
}

func threadFlags(thread igcore.ThreadView) string {
	flags := make([]string, 0, 4)
	if thread.MarkedAsUnread {
		flags = append(flags, "unread")
	}
	if thread.IsMuted {
		flags = append(flags, "muted")
	}
	if thread.IsPinned {
		flags = append(flags, "pinned")
	}
	if thread.IsGroup {
		flags = append(flags, "group")
	}
	if len(flags) == 0 {
		return "-"
	}
	return strings.Join(flags, ",")
}
