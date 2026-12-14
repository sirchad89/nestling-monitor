// One shared capture per device. No stored media.
package main

import (
	"bufio"
	"bytes"
	"crypto/subtle"
	"crypto/tls"
	"encoding/binary"
	"fmt"
	"io"
	"net"
	"os"
	"os/signal"
	"sync"
	"sync/atomic"
	"syscall"
	"time"
)

type packet struct {
	kind  byte
	wire  []byte
	stamp int64
}
type viewer struct {
	out     chan packet
	video   bool
	waiting bool
	dead    chan struct{}
}
type hub struct {
	sync.Mutex
	always                              bool
	modeClients                         [2]bool
	fullHD                              bool
	revoked                             [2]bool
	clients                             [2]*viewer
	audio, frames, keys, slow, rejected int
	bytes                               [2]atomic.Uint64
}

var epoch = time.Now()

func (h *hub) publish(kind byte, data []byte) {
	stamp := time.Since(epoch).Microseconds()
	wire := make([]byte, len(data)+13)
	wire[0] = kind
	binary.BigEndian.PutUint32(wire[1:], uint32(len(data)))
	binary.BigEndian.PutUint64(wire[5:], uint64(stamp))
	copy(wire[13:], data)
	p := packet{kind, wire, stamp}
	h.Lock()
	defer h.Unlock()
	if kind == 'A' {
		h.audio++
	} else {
		h.frames++
		if kind == 'K' {
			h.keys++
		}
	}
	for i, v := range h.clients {
		if v == nil {
			continue
		}
		if kind != 'A' {
			if !v.video || (v.waiting && kind != 'K') {
				continue
			}
			v.waiting = false
		}
		select {
		case v.out <- p:
		default:
			close(v.dead)
			h.clients[i] = nil
			h.slow++
		}
	}
}
func (h *hub) status() {
	h.Lock()
	defer h.Unlock()
	fmt.Printf("elapsed=%d audio=%d video=%d keyframes=%d clients=%t,%t bytes=%d,%d slow=%d rejected=%d\n",
		int(time.Since(epoch).Seconds()), h.audio, h.frames, h.keys, h.clients[0] != nil, h.clients[1] != nil, h.bytes[0].Load(), h.bytes[1].Load(), h.slow, h.rejected)
}
func (h *hub) revoke(slot int) {
	h.Lock()
	defer h.Unlock()
	h.revoked[slot] = true
	if v := h.clients[slot]; v != nil {
		close(v.dead)
		h.clients[slot] = nil
	}
}
func (h *hub) serve(c net.Conn, codes [2]string) {
	defer c.Close()
	c.SetDeadline(time.Now().Add(7 * time.Second))
	auth := make([]byte, 16)
	if _, err := io.ReadFull(c, auth); err != nil {
		return
	}
	// The bootstrap HTTPS listener and the relay share one port, never concurrently.
	// Consume only this fixed request. Legacy viewers send just the code.
	const prelude = "GET /cgi-bin/boot HTTP/1.0\r\nAuthorization: Bearer "
	if string(auth) == prelude[:16] {
		tail := make([]byte, len(prelude)-16+16+4)
		if _, err := io.ReadFull(c, tail); err != nil || !bytes.HasPrefix(tail, []byte(prelude[16:])) || !bytes.HasSuffix(tail, []byte("\r\n\r\n")) {
			return
		}
		copy(auth, tail[len(tail)-20:len(tail)-4])
	}
	slot := -1
	for i, code := range codes {
		if subtle.ConstantTimeCompare(auth, []byte(code)) == 1 {
			slot = i
		}
	}
	h.Lock()
	if slot < 0 || h.revoked[slot] || h.clients[slot] != nil {
		h.rejected++
		h.Unlock()
		return
	}
	v := &viewer{make(chan packet, 32), true, true, make(chan struct{})}
	h.clients[slot] = v
	h.modeClients[slot] = false
	h.Unlock()
	defer func() {
		h.Lock()
		if h.clients[slot] == v {
			h.clients[slot] = nil
		}
		h.Unlock()
	}()
	hello := "NS01"
	if h.fullHD {
		hello = "NS02"
	}
	if _, err := c.Write([]byte(hello)); err != nil {
		return
	}
	c.SetDeadline(time.Time{})
	done := make(chan struct{})
	go func() {
		defer close(done)
		var cmd [1]byte
		for {
			if _, err := io.ReadFull(c, cmd[:]); err != nil {
				return
			}
			if cmd[0] == 'Q' || cmd[0] == 'D' || cmd[0] == 'P' {
				h.setMode(slot, v, cmd[0])
				continue
			}
			if cmd[0] != 'A' && cmd[0] != 'V' {
				return
			}
			h.Lock()
			v.video = cmd[0] == 'V'
			v.waiting = true
			h.Unlock()
		}
	}()
	for {
		select {
		case <-done:
			return
		case <-v.dead:
			return
		case p := <-v.out:
			if time.Since(epoch).Microseconds()-p.stamp > 900000 {
				return
			}
			c.SetWriteDeadline(time.Now().Add(2 * time.Second))
			if _, err := c.Write(p.wire); err != nil {
				return
			}
			h.bytes[slot].Add(uint64(len(p.wire)))
		}
	}
}

// The camera emits Annex B. Group all slices of one picture, retaining only
// the latest SPS/PPS. Never start a viewer in the middle of a GOP.
func annex(b []byte, eof bool) (int, []byte, error) {
	pos := bytes.Index(b, []byte{0, 0, 1})
	if pos < 0 {
		if eof {
			return len(b), nil, nil
		}
		return 0, nil, nil
	}
	if pos > 0 {
		return pos, nil, nil
	}
	next := bytes.Index(b[3:], []byte{0, 0, 1})
	if next < 0 && !eof {
		return 0, nil, nil
	}
	end := len(b)
	if next >= 0 {
		end = next + 3
	}
	return end, bytes.TrimRight(b[3:end], "\x00"), nil
}
func (h *hub) video(r io.Reader) error {
	scan := bufio.NewScanner(r)
	scan.Buffer(make([]byte, 65536), 1<<20)
	scan.Split(annex)
	var sps, pps, au []byte
	key := false
	flush := func() {
		if len(au) > 0 {
			if key {
				if sps != nil && pps != nil {
					h.publish('K', bytes.Join([][]byte{sps, pps, au}, nil))
				}
			} else {
				h.publish('V', au)
			}
		}
		au = nil
		key = false
	}
	start := []byte{0, 0, 0, 1}
	for scan.Scan() {
		n := scan.Bytes()
		if len(n) < 2 {
			continue
		}
		kind := n[0] & 31
		switch kind {
		case 7, 8, 9:
			flush()
			if kind == 7 {
				sps = append(append([]byte{}, start...), n...)
			}
			if kind == 8 {
				pps = append(append([]byte{}, start...), n...)
			}
		case 1, 5:
			if n[1]&128 != 0 {
				flush()
			}
			if len(au)+len(n) > 1<<20 {
				return fmt.Errorf("oversized frame")
			}
			key = key || kind == 5
			au = append(au, start...)
			au = append(au, n...)
		}
	}
	flush()
	return scan.Err()
}
func (h *hub) sound(r io.Reader) error {
	for {
		b := make([]byte, 2560) // 40ms stereo PCM at 16 kHz
		if _, err := io.ReadFull(r, b); err != nil {
			return err
		}
		h.publish('A', b)
	}
}

// Only an explicit service launch removes the diagnostic session deadline.
func expiry(mode string) <-chan time.Time {
	if mode == "continuous" {
		return nil
	}
	return time.After(45 * time.Minute)
}

type progress struct {
	audio, frames, stalls int
}

func (p *progress) update(audio, frames int) bool {
	if p.audio == audio || p.frames == frames {
		p.stalls++
	} else {
		p.stalls = 0
	}
	p.audio, p.frames = audio, frames
	return p.stalls >= 3
}

func run() error {
	if len(os.Args) != 4 {
		return fmt.Errorf("expected address, video and PCM devices")
	}
	ip := net.ParseIP(os.Args[1]).To4()
	if ip == nil || ip[0] != 192 || ip[1] != 168 || ip[2] != 1 || ip[3] == 0 || ip[3] == 255 {
		return fmt.Errorf("wrong home interface")
	}
	var codes [2]string
	f, e := os.Open("codes")
	if e != nil {
		return e
	}
	_, e = fmt.Fscan(f, &codes[0], &codes[1])
	f.Close()
	if e != nil || codes[0] == codes[1] || len(codes[0]) != 16 || len(codes[1]) != 16 {
		return fmt.Errorf("invalid pairing config")
	}
	cert, e := tls.LoadX509KeyPair("server.pem", "server.key")
	if e != nil {
		return e
	}
	bind := ip.String()
	if os.Getenv("NESTLING_CHECK") == "1" {
		bind = "127.0.0.1"
	}
	listener, e := tls.Listen("tcp4", net.JoinHostPort(bind, "8447"), &tls.Config{
		NextProtos: []string{"nestling/1.1"}, Certificates: []tls.Certificate{cert}, MinVersion: tls.VersionTLS12, CurvePreferences: []tls.CurveID{tls.X25519, tls.CurveP256},
		CipherSuites: []uint16{tls.TLS_ECDHE_ECDSA_WITH_CHACHA20_POLY1305_SHA256, tls.TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256},
	})
	if e != nil {
		return e
	}
	defer listener.Close()
	quit := make(chan os.Signal, 1)
	signal.Notify(quit, syscall.SIGTERM, os.Interrupt)
	defer signal.Stop(quit)
	h := new(hub)
	res := "width=1280,height=720"
	fps := "--set-parm=15"
	if os.Getenv("NESTLING_SD") == "1" {
		res = "width=640,height=480"
	} else if os.Getenv("NESTLING_FULLHD") == "1" {
		res = "width=1920,height=1080"
		fps = "--set-parm=30"
		h.fullHD = true
	}
	specs := []captureSpec{
		{[]string{"./arecord", "-q", "-D", os.Args[3], "-t", "raw", "-f", "S16_LE", "-c", "2", "-r", "16000", "--period-time=40000", "--buffer-time=240000"}, h.sound},
		{[]string{"./v4l2-ctl", "-d", os.Args[2], "--set-fmt-video=" + res + ",pixelformat=H264", fps, "--stream-mmap=4", "--stream-to=-"}, h.video},
	}
	continuous := os.Getenv("NESTLING_RUN") == "continuous" && os.Getenv("NESTLING_CHECK") != "1"
	var active *capture
	defer func() { active.close() }()
	if !continuous {
		active, e = startCapture(specs, time.Now(), 0, 0, 0)
		if e != nil {
			return e
		}
	} else {
		for slot, path := range []string{"revoke-1", "revoke-2"} {
			if _, err := os.Stat(path); err == nil {
				h.revoke(slot)
			}
		}
		if e = reportCapture("sleeping"); e != nil {
			return e
		}
		if e = os.WriteFile("ready", []byte("ready"), 0600); e != nil {
			return e
		}
	}
	if os.Getenv("NESTLING_CHECK") == "1" {
		return h.check(codes, cert, listener)
	}
	sem := make(chan struct{}, 5)
	go func() {
		for {
			conn, err := listener.Accept()
			if err != nil {
				return
			}
			src := conn.RemoteAddr().(*net.TCPAddr).IP.To4()
			if src == nil || !bytes.Equal(src[:3], ip[:3]) {
				conn.Close()
				continue
			}
			select {
			case sem <- struct{}{}:
				go func() { defer func() { <-sem }(); h.serve(conn, codes) }()
			default:
				conn.Close()
			}
		}
	}()
	tick := time.NewTicker(5 * time.Second)
	defer tick.Stop()
	deadline := expiry(os.Getenv("NESTLING_RUN"))
	var policy demand
	poll := time.NewTicker(250 * time.Millisecond)
	defer poll.Stop()
	defer h.status()
	for {
		select {
		case <-deadline:
			return nil
		case <-quit:
			return nil
		case <-poll.C:
			if active != nil && len(active.ended) > 0 {
				return fmt.Errorf("capture child exited")
			}
			if !continuous {
				continue
			}
			now := time.Now()
			clients, always, a, f, k := h.demandState()
			want := policy.wanted(now, clients, always)
			if want && active == nil {
				active, e = startCapture(specs, now, a, f, k)
				if e != nil {
					return e
				}
				if e = reportCapture("awake"); e != nil {
					return e
				}
			} else if !want && active != nil {
				active.close()
				active = nil
				if e = reportCapture("sleeping"); e != nil {
					return e
				}
			}
		case <-tick.C:
			for slot, path := range []string{"revoke-1", "revoke-2"} {
				if _, err := os.Stat(path); err == nil {
					h.revoke(slot)
				}
			}
			h.status()
			h.Lock()
			ok := h.audio > 0 && h.keys > 0 && h.frames > 0
			audio, frames, keys := h.audio, h.frames, h.keys
			h.Unlock()
			if continuous && active != nil {
				if err := active.check(time.Now(), audio, frames, keys); err != nil {
					return err
				}
			}
			if !continuous && ok {
				if _, err := os.Stat("ready"); os.IsNotExist(err) {
					if err = os.WriteFile("ready", []byte("ready"), 0600); err != nil {
						return err
					}
				}
			}
			if !continuous && !ok && time.Since(epoch) > 18*time.Second {
				return fmt.Errorf("no usable keyframe/audio")
			}
			if _, err := os.Stat("stop"); err == nil {
				return nil
			}
		}
	}
}
func main() {
	if err := run(); err != nil {
		fmt.Println(err)
		os.Exit(1)
	}
}
