package main

import (
	"io"
	"os"
	"testing"
	"time"
)

func TestSleep(t *testing.T) {
	h := new(hub)
	d := new(demand)
	start := time.Now()
	check := func(seconds int, expected bool) {
		t.Helper()
		clients, always, _, _, _ := h.demandState()
		if d.wanted(start.Add(time.Duration(seconds)*time.Second), clients, always) != expected {
			t.Fatal(seconds)
		}
	}
	check(0, false)
	h.clients[0] = &viewer{video: false, dead: make(chan struct{})}
	check(1, true)
	h.clients[1] = &viewer{video: true, dead: make(chan struct{})}
	check(2, true)
	h.revoke(0)
	check(120, true)
	h.clients[1] = nil
	check(149, true)
	h.clients[1] = &viewer{}
	check(149, true)
	h.clients[1] = nil
	check(178, true)
	check(179, false)
	check(3600, false)
	h.clients[1] = &viewer{}
	check(3601, true)
}

func TestSharedMode(t *testing.T) {
	h := new(hub)
	a := &viewer{out: make(chan packet, 8), dead: make(chan struct{})}
	b := &viewer{out: make(chan packet, 8), dead: make(chan struct{})}
	h.clients = [2]*viewer{a, b}
	h.setMode(0, a, 'P')
	if h.always {
		t.Fatal("not opted in")
	}
	h.setMode(0, a, 'Q')
	if (<-a.out).wire[13] != 0 {
		t.Fatal("not defaulting to sleep")
	}
	h.setMode(0, a, 'P')
	if len(b.out) != 0 || (<-a.out).wire[13] != 1 {
		t.Fatal("legacy client")
	}
	h.setMode(1, b, 'Q')
	if (<-b.out).wire[13] != 1 {
		t.Fatal("different setting")
	}
	h.revoke(0)
	h.setMode(0, a, 'D')
	if !h.always {
		t.Fatal("revoked command")
	}
	h.setMode(1, b, 'D')
	if h.always || (<-b.out).wire[13] != 0 {
		t.Fatal("did not reset")
	}
}

// Child fixture holds its pipe open until the capture controller releases it.
func TestDeviceFixture(t *testing.T) {
	if os.Getenv("NESTLING_DEVICE_FIXTURE") != "yes" {
		return
	}
	os.Stdout.Write([]byte{1})
	time.Sleep(30 * time.Second)
}
func TestReopenDevices(t *testing.T) {
	t.Setenv("NESTLING_DEVICE_FIXTURE", "yes")
	exe, err := os.Executable()
	if err != nil {
		t.Fatal(err)
	}
	ready := make(chan struct{}, 2)
	device := captureSpec{[]string{exe, "-test.run=^TestDeviceFixture$"}, func(r io.Reader) error {
		var buf [1]byte
		if _, err := io.ReadFull(r, buf[:]); err != nil {
			return err
		}
		ready <- struct{}{}
		_, err := io.Copy(io.Discard, r)
		return err
	}}
	for range 2 {
		c, err := startCapture([]captureSpec{device, device}, time.Now(), 0, 0, 0)
		if err != nil {
			t.Fatal(err)
		}
		for range 2 {
			select {
			case <-ready:
			case <-time.After(4 * time.Second):
				c.close()
				t.Fatal("no data")
			}
		}
		children := c.cmds
		c.close()
		for _, child := range children {
			if child.ProcessState == nil {
				t.Fatal("child was not reaped")
			}
		}
	}
	if _, err := startCapture([]captureSpec{device, {args: []string{"./missing-device-fixture"}}}, time.Now(), 0, 0, 0); err == nil {
		t.Fatal("partial start")
	}
}
func TestWakeRequiresNewKeyframe(t *testing.T) {
	t0 := time.Now()
	c := capture{started: t0, initialKeys: 5}
	if c.check(t0.Add(20*time.Second), 21, 32, 5) == nil {
		t.Fatal("old sync frame")
	}
	if c.check(t0.Add(21*time.Second), 22, 33, 6) != nil {
		t.Fatal("fresh frames")
	}
}
