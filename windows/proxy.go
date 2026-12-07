package main

import (
	"bytes"
	"encoding/json"
	"io"
	"net/http"
	"net/url"
	"strings"
	"time"
)

type ProxyRequest struct {
	URL     string            `json:"url"`
	Headers map[string]string `json:"headers"`
	Body    json.RawMessage   `json:"body"`
	Stream  bool              `json:"stream"`
}

func buildUpstreamHTTPClient(rawProxy string) (*http.Client, error) {
	tr := &http.Transport{
		Proxy:                 http.ProxyFromEnvironment,
		MaxIdleConns:          16,
		IdleConnTimeout:       60 * time.Second,
		TLSHandshakeTimeout:   15 * time.Second,
		ResponseHeaderTimeout: 45 * time.Second,
	}
	p := strings.TrimSpace(rawProxy)
	if p != "" {
		parsed, err := url.Parse(p)
		if err != nil || (parsed.Scheme != "http" && parsed.Scheme != "https") || parsed.Host == "" {
			return nil, errInvalidProxy
		}
		tr.Proxy = http.ProxyURL(parsed)
	}
	return &http.Client{
		Transport: tr,
	}, nil
}

var errInvalidProxy = &proxyError{msg: "HTTP 代理地址格式无效，请填写如 http://127.0.0.1:7890"}

type proxyError struct{ msg string }

func (e *proxyError) Error() string { return e.msg }

func isSafeForwardHeader(k string) bool {
	switch strings.ToLower(strings.TrimSpace(k)) {
	case "", "host", "connection", "content-length", "transfer-encoding",
		"upgrade", "proxy-connection", "proxy-authorization", "cookie",
		"accept-encoding":
		return false
	default:
		return true
	}
}

func (s *AppServer) handleProxy(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
		return
	}
	if !s.checkToken(r) {
		http.Error(w, "forbidden", http.StatusForbidden)
		return
	}

	var preq ProxyRequest
	dec := json.NewDecoder(io.LimitReader(r.Body, 4<<20))
	if err := dec.Decode(&preq); err != nil {
		http.Error(w, "invalid proxy payload: "+err.Error(), http.StatusBadRequest)
		return
	}

	targetURL, err := url.Parse(strings.TrimSpace(preq.URL))
	if err != nil || (targetURL.Scheme != "http" && targetURL.Scheme != "https") || targetURL.Host == "" {
		http.Error(w, "invalid target url", http.StatusBadRequest)
		return
	}

	cfg := s.store.Get()
	client, err := buildUpstreamHTTPClient(cfg.HTTPProxy)
	if err != nil {
		http.Error(w, err.Error(), http.StatusBadRequest)
		return
	}

	reqBody := bytes.TrimSpace(preq.Body)
	if len(reqBody) == 0 {
		reqBody = []byte("{}")
	}

	upReq, err := http.NewRequestWithContext(r.Context(), http.MethodPost, targetURL.String(), bytes.NewReader(reqBody))
	if err != nil {
		http.Error(w, "create upstream request failed: "+err.Error(), http.StatusBadRequest)
		return
	}
	for k, v := range preq.Headers {
		if isSafeForwardHeader(k) {
			upReq.Header.Set(k, v)
		}
	}
	if upReq.Header.Get("Content-Type") == "" {
		upReq.Header.Set("Content-Type", "application/json")
	}

	upResp, err := client.Do(upReq)
	if err != nil {
		http.Error(w, "upstream request failed: "+err.Error(), http.StatusBadGateway)
		return
	}
	defer upResp.Body.Close()

	if ctype := upResp.Header.Get("Content-Type"); ctype != "" {
		w.Header().Set("Content-Type", ctype)
	} else {
		w.Header().Set("Content-Type", "application/json; charset=utf-8")
	}
	w.Header().Set("Cache-Control", "no-cache")
	w.WriteHeader(upResp.StatusCode)

	flusher, _ := w.(http.Flusher)
	buf := make([]byte, 4096)
	for {
		n, readErr := upResp.Body.Read(buf)
		if n > 0 {
			if _, writeErr := w.Write(buf[:n]); writeErr != nil {
				return
			}
			if flusher != nil {
				flusher.Flush()
			}
		}
		if readErr != nil {
			return
		}
	}
}
