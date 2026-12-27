package main

import (
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

// The app's CrashReporterTest.kt builds this same report, so a change on one side fails a test.
const sampleCrashReport = `{"v":1,"app":"2.0 (2)","android":36,"device":"Google Pixel 9","day":"2026-12-27",` +
	`"causes":[{"type":"java.lang.IllegalStateException","frames":["com.competitivewords.app.ui.AppViewModel.<init>(AppViewModel.kt:42)","com.competitivewords.app.ui.AppViewModel$load$1.invoke(Unknown)"]},` +
	`{"type":"java.io.IOException","frames":["java.io.File.read(Native)"]}]}`

func crashTestServer(t *testing.T) (*SignalingServer, *[]string) {
	t.Helper()
	srv := NewSignalingServer(time.Minute)
	srv.trustFlyIP = true
	now := time.Date(2026, 12, 27, 12, 0, 0, 0, time.UTC)
	srv.nowFunc = func() time.Time { return now }
	var lines []string
	srv.logCrash = func(line string) { lines = append(lines, line) }
	return srv, &lines
}

func postCrash(srv *SignalingServer, ip, contentType, body string) int {
	req := httptest.NewRequest(http.MethodPost, "/crash", strings.NewReader(body))
	req.Header.Set("Content-Type", contentType)
	req.Header.Set("Fly-Client-IP", ip)
	rec := httptest.NewRecorder()
	srv.Handler().ServeHTTP(rec, req)
	return rec.Code
}

func TestCrashReportIsLoggedAsOneLineWithoutTheSender(t *testing.T) {
	srv, lines := crashTestServer(t)
	if code := postCrash(srv, "203.0.113.7", "application/json; charset=utf-8", sampleCrashReport); code != http.StatusNoContent {
		t.Fatalf("expected 204, got %d", code)
	}
	if len(*lines) != 1 || (*lines)[0] != "crash_report "+sampleCrashReport {
		t.Fatalf("unexpected log: %q", *lines)
	}
}

func TestCrashReportRejectsAnythingElse(t *testing.T) {
	long := strings.Repeat("a", 301)
	bad := map[string]string{
		"empty":           ``,
		"not JSON":        `hello`,
		"unknown field":   strings.Replace(sampleCrashReport, `"v":1`, `"v":1,"player":"Ann"`, 1),
		"message text":    strings.Replace(sampleCrashReport, "IllegalStateException", "IllegalStateException: room ABC234", 1),
		"line break":      strings.Replace(sampleCrashReport, "Google Pixel 9", `Pixel\ncrash_report {}`, 1),
		"trailing data":   sampleCrashReport + sampleCrashReport,
		"no causes":       `{"v":1,"app":"2.0 (2)","android":36,"device":"Pixel","day":"2026-12-27","causes":[]}`,
		"wrong version":   strings.Replace(sampleCrashReport, `"v":1`, `"v":2`, 1),
		"long frame":      strings.Replace(sampleCrashReport, "java.io.File.read(Native)", long, 1),
		"time of day":     strings.Replace(sampleCrashReport, "2026-12-27", "2026-12-27T10:00", 1),
		"too many frames": strings.Replace(sampleCrashReport, `"java.io.File.read(Native)"`, strings.TrimSuffix(strings.Repeat(`"a",`, maxFramesPerCause+1), ","), 1),
	}
	for name, body := range bad {
		srv, lines := crashTestServer(t)
		if code := postCrash(srv, "203.0.113.7", "application/json", body); code != http.StatusBadRequest {
			t.Errorf("%s: expected 400, got %d", name, code)
		}
		if len(*lines) != 0 {
			t.Errorf("%s: logged %q", name, *lines)
		}
	}

	srv, lines := crashTestServer(t)
	if code := postCrash(srv, "203.0.113.7", "application/json", strings.Repeat(" ", maxCrashReportBytes+1)); code != http.StatusRequestEntityTooLarge {
		t.Errorf("expected 413, got %d", code)
	}
	// The types a web page may post to another site without asking first.
	if code := postCrash(srv, "203.0.113.7", "text/plain", sampleCrashReport); code != http.StatusUnsupportedMediaType {
		t.Errorf("expected 415, got %d", code)
	}
	rec := httptest.NewRecorder()
	srv.Handler().ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/crash", nil))
	if rec.Code != http.StatusMethodNotAllowed {
		t.Errorf("expected 405, got %d", rec.Code)
	}
	if len(*lines) != 0 {
		t.Errorf("logged %q", *lines)
	}
}

func TestCrashReportsAreRateLimitedPerSenderAndInTotal(t *testing.T) {
	srv, lines := crashTestServer(t)
	for i := 0; i < 5; i++ {
		if code := postCrash(srv, "203.0.113.7", "application/json", sampleCrashReport); code != http.StatusNoContent {
			t.Fatalf("report %d: got %d", i, code)
		}
	}
	if code := postCrash(srv, "203.0.113.7", "application/json", sampleCrashReport); code != http.StatusTooManyRequests {
		t.Fatalf("expected 429 for one sender, got %d", code)
	}
	if code := postCrash(srv, "203.0.113.8", "application/json", sampleCrashReport); code != http.StatusNoContent {
		t.Fatalf("another sender should still get through, got %d", code)
	}

	srv.crashTotalLimiter = newIPRateLimiter(0, 1)
	postCrash(srv, "203.0.113.9", "application/json", sampleCrashReport)
	before := len(*lines)
	if code := postCrash(srv, "203.0.113.10", "application/json", sampleCrashReport); code != http.StatusTooManyRequests {
		t.Fatalf("expected 429 in total, got %d", code)
	}
	if len(*lines) != before {
		t.Fatal("a refused report was logged")
	}
}
