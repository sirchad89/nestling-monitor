package main

import (
	"encoding/binary"
	"fmt"
	"io"
	"os"
	"os/exec"
	"time"
)

// Q opts into mode replies. Legacy viewers only receive media.
// Keep the override in RAM. Restarting the relay restores on-demand capture.
func (h *hub) setMode(slot int, v *viewer, command byte) {
	h.Lock()
	defer h.Unlock()
	if h.clients[slot] != v || h.revoked[slot] {
		return
	}
	if command == 'Q' {
		h.modeClients[slot] = true
	} else if h.modeClients[slot] && (command == 'P' || command == 'D') {
		h.always = command == 'P'
	} else {
		return
	}
	stamp := time.Since(epoch).Microseconds()
	wire := make([]byte, 14)
	wire[0] = 'M'
	binary.BigEndian.PutUint32(wire[1:], 1)
	binary.BigEndian.PutUint64(wire[5:], uint64(stamp))
	if h.always {
		wire[13] = 1
	}
	for i, viewer := range h.clients {
		if viewer == nil || !h.modeClients[i] || (command == 'Q' && i != slot) {
			continue
		}
		select {
		case viewer.out <- packet{'M', wire, stamp}:
		default:
			close(viewer.dead)
			h.clients[i] = nil
			h.slow++
		}
	}
}

const idleDelay = 30 * time.Second

// One owner (the relay event loop) controls the lifetime of both children.
// A short interruption keeps the encoder warm without losing the other viewer.
type demand struct {
	until time.Time
}

func (d *demand) wanted(now time.Time, clients, always bool) bool {
	if clients || always {
		d.until = now.Add(idleDelay)
		return true
	}
	return now.Before(d.until)
}

type captureSpec struct {
	args    []string
	consume func(io.Reader) error
}
type capture struct {
	cmds        []*exec.Cmd
	ended       chan string
	started     time.Time
	progress    progress
	initialKeys int
}

func startCapture(specs []captureSpec, now time.Time, audio, frames, keys int) (*capture, error) {
	c := &capture{ended: make(chan string, len(specs)), started: now, initialKeys: keys,
		progress: progress{audio: audio, frames: frames}}
	for _, s := range specs {
		cmd := exec.Command(s.args[0], s.args[1:]...)
		r, err := cmd.StdoutPipe()
		if err == nil {
			err = cmd.Start()
		}
		if err != nil {
			if r != nil {
				r.Close()
			}
			c.close()
			return nil, err
		}
		c.cmds = append(c.cmds, cmd)
		go func() {
			s.consume(r)
			c.ended <- s.args[0]
		}()
	}
	return c, nil
}

// Reap both children and finish draining pipes before reusing the devices.
func (c *capture) close() {
	if c == nil {
		return
	}
	for _, cmd := range c.cmds {
		cmd.Process.Kill()
	}
	for range c.cmds {
		<-c.ended
	}
	for _, cmd := range c.cmds {
		cmd.Wait()
	}
	c.cmds = nil
}

func (c *capture) check(now time.Time, audio, frames, keys int) error {
	if c.progress.update(audio, frames) {
		return fmt.Errorf("capture stalled")
	}
	if now.Sub(c.started) > 18*time.Second && keys == c.initialKeys {
		return fmt.Errorf("no sync frame after wake")
	}
	return nil
}

func (h *hub) demandState() (bool, bool, int, int, int) {
	h.Lock()
	defer h.Unlock()
	return h.clients[0] != nil || h.clients[1] != nil, h.always, h.audio, h.frames, h.keys
}

func reportCapture(state string) error {
	return os.WriteFile("capture-state", []byte(state+"\n"), 0600)
}
