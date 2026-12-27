package main

import (
	"bytes"
	"encoding/json"
	"io"
	"log"
	"mime"
	"net/http"
	"regexp"
)

const (
	maxCrashReportBytes  = 16 * 1024
	maxCrashCauses       = 4
	maxFramesPerCause    = 30
	crashReportLogPrefix = "crash_report "
)

// crashReport is what the Android app sends after a crash when its player has turned crash reports
// on. It holds no message text, player ID or time of day. The app builds it in CrashReport.kt; both
// test suites check the same sample.
type crashReport struct {
	Version int          `json:"v"`
	App     string       `json:"app"`
	Android int          `json:"android"`
	Device  string       `json:"device"`
	Day     string       `json:"day"`
	Causes  []crashCause `json:"causes"`
}

type crashCause struct {
	Type   string   `json:"type"`
	Frames []string `json:"frames"`
}

var (
	crashAppPattern    = regexp.MustCompile(`^[0-9A-Za-z._-]{1,32} \([0-9]{1,10}\)$`)
	crashDevicePattern = regexp.MustCompile(`^[0-9A-Za-z _.,()+/-]{1,80}$`)
	crashDayPattern    = regexp.MustCompile(`^[0-9]{4}-[0-9]{2}-[0-9]{2}$`)
	crashCodePattern   = regexp.MustCompile(`^[0-9A-Za-z_$.<>:()-]{1,300}$`)
)

func (r *crashReport) valid() bool {
	if r.Version != 1 || r.Android < 1 || r.Android > 1000 ||
		!crashAppPattern.MatchString(r.App) ||
		!crashDevicePattern.MatchString(r.Device) ||
		!crashDayPattern.MatchString(r.Day) ||
		len(r.Causes) == 0 || len(r.Causes) > maxCrashCauses {
		return false
	}
	for _, c := range r.Causes {
		if !crashCodePattern.MatchString(c.Type) || len(c.Frames) > maxFramesPerCause {
			return false
		}
		for _, f := range c.Frames {
			if !crashCodePattern.MatchString(f) {
				return false
			}
		}
	}
	return true
}

// handleCrashReport writes one report to the server log as one line and keeps nothing else. The
// sender's IP is used only by the in-memory rate limiter and is never logged.
func (s *SignalingServer) handleCrashReport(w http.ResponseWriter, r *http.Request) {
	setSecurityHeaders(w)
	if r.Method != http.MethodPost {
		w.Header().Set("Allow", http.MethodPost)
		http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
		return
	}
	// A web page can't send this type to another site without a CORS preflight, which this server refuses.
	if mt, _, err := mime.ParseMediaType(r.Header.Get("Content-Type")); err != nil || mt != "application/json" {
		http.Error(w, "unsupported media type", http.StatusUnsupportedMediaType)
		return
	}
	now := s.nowFunc()
	if !s.crashIPLimiter.Allow(s.extractClientIP(r), now) || !s.crashTotalLimiter.Allow("all", now) {
		http.Error(w, "too many crash reports", http.StatusTooManyRequests)
		return
	}
	body, err := io.ReadAll(http.MaxBytesReader(w, r.Body, maxCrashReportBytes))
	if err != nil {
		http.Error(w, "crash report too large or cut off", http.StatusRequestEntityTooLarge)
		return
	}
	var report crashReport
	dec := json.NewDecoder(bytes.NewReader(body))
	dec.DisallowUnknownFields()
	if err := dec.Decode(&report); err != nil || dec.More() || !report.valid() {
		http.Error(w, "invalid crash report", http.StatusBadRequest)
		return
	}
	// Log what was checked, not the raw body.
	var line bytes.Buffer
	enc := json.NewEncoder(&line)
	enc.SetEscapeHTML(false)
	if err := enc.Encode(report); err != nil {
		http.Error(w, "internal error", http.StatusInternalServerError)
		return
	}
	s.logCrash(crashReportLogPrefix + string(bytes.TrimSpace(line.Bytes())))
	w.WriteHeader(http.StatusNoContent)
}

func logCrashLine(line string) { log.Print(line) }
