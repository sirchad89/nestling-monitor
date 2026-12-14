package main

import (
	"bytes"
	"crypto/tls"
	"crypto/x509"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"net"
	"os"
	"time"
)

type readings struct {
	audio, video, keys int
	n                  int64
}

func (h *hub) check(codes [2]string, cert tls.Certificate, listener net.Listener) error {
	defer h.status()
	count := 2
	if os.Getenv("NESTLING_ONE") == "1" {
		count = 1
	}
	go func() {
		for i := 0; i < count; i++ {
			conn, err := listener.Accept()
			if err != nil {
				return
			}
			go h.serve(conn, codes)
		}
	}()
	reports := make(chan readings, 2)
	for _, code := range codes[:count] {
		go func() {
			var stats readings
			defer func() { reports <- stats }()
			conn, err := tls.DialWithDialer(&net.Dialer{Timeout: 5 * time.Second}, "tcp4", listener.Addr().String(), &tls.Config{
				MinVersion: tls.VersionTLS12, CurvePreferences: []tls.CurveID{tls.X25519},
				InsecureSkipVerify: true, // full DER pin, no public names or external CAs
				VerifyPeerCertificate: func(raw [][]byte, _ [][]*x509.Certificate) error {
					if len(raw) != 1 || !bytes.Equal(raw[0], cert.Certificate[0]) {
						return errors.New("certificate mismatch")
					}
					return nil
				},
			})
			if err != nil {
				fmt.Println("Local TLS handshake failed", err)
				return
			}
			defer conn.Close()
			conn.SetDeadline(time.Now().Add(16 * time.Second))
			if _, err := conn.Write([]byte(code)); err != nil {
				return
			}
			var hello [4]byte
			if _, err := io.ReadFull(conn, hello[:]); err != nil || string(hello[:]) != "NS01" {
				return
			}
			var header [13]byte
			for {
				if _, err := io.ReadFull(conn, header[:]); err != nil {
					return
				}
				size := binary.BigEndian.Uint32(header[1:])
				if size > 1100000 {
					return
				}
				if _, err := io.CopyN(io.Discard, conn, int64(size)); err != nil {
					return
				}
				stats.n += int64(size)
				switch header[0] {
				case 'K':
					stats.keys++
					stats.video++
				case 'A':
					stats.audio++
				case 'V':
					stats.video++
				}
			}
		}()
	}
	ok := true
	for range count {
		r := <-reports
		fmt.Printf("TLS loopback audioBlocks=%d frames=%d sync=%d payload=%d\n", r.audio, r.video, r.keys, r.n)
		if r.audio < 250 || r.video < 130 || r.keys < 1 {
			ok = false
		}
	}
	if !ok {
		return errors.New("short or stalled loopback stream")
	}
	return nil
}
