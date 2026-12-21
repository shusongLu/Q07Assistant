// SPDX-License-Identifier: GPL-2.0-or-later
package wav2wem

import (
	"bytes"
	"os"
	"testing"
)

func TestFinalWemPreview(t *testing.T) {
	d, err := os.ReadFile("testdata/sample.wem")
	if err != nil {
		t.Fatal(err)
	}
	src, err := os.ReadFile("testdata/sample.ogg")
	if err != nil {
		t.Fatal(err)
	}
	ogg, err := PreviewOgg(d)
	if err != nil {
		t.Fatal(err)
	}
	a, b := demuxPackets(src), demuxPackets(ogg)
	if len(a) != len(b) {
		t.Fatal("packet count")
	}
	_, modes, bits := stripSetup(a[2].data, parseIDHeader(a[0].data).channels, library())
	// WEM omits adjacent window flags and byte padding. Compare stored payloads.
	for i := 3; i < len(a); i++ {
		want, got := repackAudioPacket(a[i].data, modes, bits), repackAudioPacket(b[i].data, modes, bits)
		if len(got) == len(want)+1 && got[len(want)] == 0 {
			got = got[:len(want)]
		}
		if !bytes.Equal(want, got) {
			t.Fatalf("packet %d", i)
		}
	}
	if _, err = PreviewOgg(d[:len(d)-1]); err == nil {
		t.Fatal("accepted truncated WEM")
	}
}
