package main

import (
	"bytes"
	"crypto/ed25519"
	"crypto/rand"
	"crypto/tls"
	"crypto/x509"
	"encoding/binary"
	"io"
	"math/big"
	"net"
	"testing"
	"time"
)

func TestAnnex(t *testing.T) {
	h := new(hub)
	v := &viewer{make(chan packet, 16), true, true, make(chan struct{})}
	h.clients[0] = v
	var b bytes.Buffer
	for _, nal := range [][]byte{{1, 128}, {7, 66}, {8, 33}, {5, 128}, {5, 64}, {1, 128}, {1, 128}} {
		b.Write([]byte{0, 0, 0, 1})
		b.Write(nal)
	}
	if err := h.video(&b); err != nil {
		t.Fatal(err)
	}
	if len(v.out) != 3 {
		t.Fatal(len(v.out))
	}
	p := <-v.out
	if p.kind != 'K' || bytes.Count(p.wire[13:], []byte{0, 0, 0, 1}) != 4 {
		t.Fatal("not a complete sync frame")
	}
}
func TestBackpressure(t *testing.T) {
	h := new(hub)
	for i := range h.clients {
		h.clients[i] = &viewer{make(chan packet, 1), true, false, make(chan struct{})}
	}
	for range 10 {
		h.publish('A', []byte{1})
		<-h.clients[1].out
	}
	if h.slow != 1 || h.clients[0] != nil || h.clients[1] == nil {
		t.Fatal("isolation")
	}
}
func TestTwoTLS(t *testing.T) {
	t.Run("720p", func(t *testing.T) { testPair(t, false, "NS01") })
	t.Run("1080p", func(t *testing.T) { testPair(t, true, "NS02") })
}
func testPair(t *testing.T, fullHD bool, expected string) {
	pub, key, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	leaf := &x509.Certificate{SerialNumber: big.NewInt(1), NotBefore: time.Now().Add(-time.Minute), NotAfter: time.Now().Add(time.Hour), DNSNames: []string{"relay.test"}}
	der, err := x509.CreateCertificate(rand.Reader, leaf, leaf, pub, key)
	if err != nil {
		t.Fatal(err)
	}
	cert := tls.Certificate{Certificate: [][]byte{der}, PrivateKey: key}
	roots := x509.NewCertPool()
	parsed, err := x509.ParseCertificate(der)
	if err != nil {
		t.Fatal(err)
	}
	roots.AddCert(parsed)
	h := new(hub)
	h.fullHD = fullHD
	codes := [2]string{"1111111111111111", "2222222222222222"}
	connect := func(code string, ok bool) net.Conn {
		a, b := net.Pipe()
		go h.serve(tls.Server(a, &tls.Config{Certificates: []tls.Certificate{cert}, NextProtos: []string{"nestling/1.1"}}), codes)
		cfg := &tls.Config{RootCAs: roots, ServerName: "relay.test"}
		if fullHD && code == codes[0] {
			cfg.NextProtos = []string{"nestling/1.1", "http/1.1"}
		}
		c := tls.Client(b, cfg)
		c.SetDeadline(time.Now().Add(3 * time.Second))
		request := code
		if fullHD {
			request = "GET /cgi-bin/boot HTTP/1.0\r\nAuthorization: Bearer " + code + "\r\n\r\n"
		}
		if _, e := c.Write([]byte(request)); e != nil {
			t.Fatal(e)
		}
		var hello [4]byte
		_, e := io.ReadFull(c, hello[:])
		if ok != (e == nil && string(hello[:]) == expected) {
			t.Fatal("authentication", e)
		}
		t.Cleanup(func() { b.Close() })
		return c
	}
	connect("0000000000000000", false)
	if clients, always, _, _, _ := h.demandState(); clients || always {
		t.Fatal("rejected viewer woke capture")
	}
	a := connect(codes[0], true)
	b := connect(codes[1], true)
	connect(codes[0], false)
	read := func(c net.Conn, kind byte) byte {
		var hdr [13]byte
		if _, e := io.ReadFull(c, hdr[:]); e != nil {
			t.Fatal(e)
		}
		if hdr[0] != kind || binary.BigEndian.Uint32(hdr[1:]) != 1 {
			t.Fatal("bad packet")
		}
		if _, e := io.ReadFull(c, hdr[:1]); e != nil {
			t.Fatal(e)
		}
		return hdr[0]
	}
	if fullHD {
		if a.(*tls.Conn).ConnectionState().NegotiatedProtocol != "nestling/1.1" {
			t.Fatal("mode protocol")
		}
		for _, cmd := range []byte("QPD") {
			if _, err := a.Write([]byte{cmd}); err != nil {
				t.Fatal(err)
			}
			if (read(a, 'M') == 1) != (cmd == 'P') {
				t.Fatal("shared camera mode")
			}
		}
	}
	mode := func(ch byte) {
		if _, e := a.Write([]byte{ch}); e != nil {
			t.Fatal(e)
		}
		for range 100 {
			h.Lock()
			v := h.clients[0].video
			h.Unlock()
			if v == (ch == 'V') {
				return
			}
			time.Sleep(time.Millisecond)
		}
		t.Fatal("mode did not change")
	}
	h.publish('K', []byte{1})
	read(a, 'K')
	read(b, 'K')
	mode('A')
	h.publish('V', []byte{1})
	h.publish('A', []byte{1})
	read(a, 'A')
	read(b, 'V')
	read(b, 'A')
	mode('V')
	h.publish('V', []byte{1})
	h.publish('K', []byte{1})
	read(a, 'K')
	read(b, 'V')
	read(b, 'K')
	// Drop the transport without a TLS close, as when a phone loses Wi-Fi.
	// The other viewer keeps receiving audio and video during every retry.
	for round := 0; round < 5; round++ {
		a.(*tls.Conn).NetConn().Close()
		until := time.Now().Add(time.Second)
		for {
			h.Lock()
			free := h.clients[0] == nil
			h.Unlock()
			if free {
				break
			}
			if time.Now().After(until) {
				t.Fatal("disconnected slot remained occupied")
			}
			time.Sleep(time.Millisecond)
		}
		h.publish('V', []byte{1})
		h.publish('A', []byte{1})
		read(b, 'V')
		read(b, 'A')
		a = connect(codes[0], true)
		if err := b.SetDeadline(time.Now().Add(3 * time.Second)); err != nil {
			t.Fatal(err)
		}
		// Rejoining must receive audio immediately and skip non-sync pictures.
		h.publish('V', []byte{1})
		h.publish('A', []byte{1})
		h.publish('K', []byte{1})
		h.publish('V', []byte{1})
		read(a, 'A')
		read(a, 'K')
		read(a, 'V')
		read(b, 'V')
		read(b, 'A')
		read(b, 'K')
		read(b, 'V')
	}
	h.revoke(0)
	var after [1]byte
	if _, err := a.Read(after[:]); err != io.EOF {
		t.Fatalf("revoked stream did not close cleanly: %v", err)
	}
	connect(codes[0], false)
	h.publish('A', []byte{1})
	read(b, 'A')
}

func TestContinuousService(t *testing.T) {
	if expiry("continuous") != nil || expiry("") == nil || expiry("Continuous") == nil {
		t.Fatal("unsafe lifetime selection")
	}
	var p progress
	for i := 1; i <= 17280; i++ {
		if p.update(i*125, i*150) {
			t.Fatal("advancing samples")
		}
	}
	a, v := p.audio, p.frames
	if p.update(a, v+1) || p.update(a, v+2) || !p.update(a, v+3) {
		t.Fatal("missing audio")
	}
	if p.update(a+1, v+4) || p.update(a+2, v+4) || p.update(a+3, v+4) || !p.update(a+4, v+4) {
		t.Fatal("video stall or reset")
	}
}
