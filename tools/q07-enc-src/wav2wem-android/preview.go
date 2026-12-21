// SPDX-License-Identifier: GPL-2.0-or-later
package wav2wem

import (
	"encoding/binary"
	"fmt"
)

var le = binary.LittleEndian

func fullBook(w *bitWriter, id int) {
	d := codebooksData
	pos := int(le.Uint32(d[len(d)-4:])) + 4*id
	c, e := safeParseCompact(d[le.Uint32(d[pos:]):le.Uint32(d[pos+4:])])
	if e != nil {
		failf("bad codebook")
	}
	w.write(0x564342, 24)
	w.write(c.dimensions, 16)
	w.write(c.entries, 24)
	if c.ordered {
		w.putBit(1)
		w.write(c.initialLen, 5)
		left := c.entries
		for _, v := range c.numbers {
			w.write(v, ilog(left))
			left -= v
		}
	} else {
		w.putBit(0)
		sparse := false
		for _, v := range c.lengths {
			if v < 0 {
				sparse = true
				break
			}
		}
		if sparse {
			w.putBit(1)
		} else {
			w.putBit(0)
		}
		for _, v := range c.lengths {
			if v < 0 {
				w.putBit(0)
				continue
			}
			if sparse {
				w.putBit(1)
			}
			w.write(uint32(v), 5)
		}
	}
	w.write(c.lookupType, 4)
	if c.lookupType == 1 {
		w.write(c.min, 32)
		w.write(c.max, 32)
		w.write(c.valueLen, 4)
		w.write(c.seqFlag, 1)
		for _, v := range c.quantvals {
			w.write(v, int(c.valueLen)+1)
		}
	}
}
func restoreSetup(setup []byte, channels uint32) ([]byte, []bool, int) {
	r := newBitReader(setup)
	w := newBitWriter()
	count := r.read(8) + 1
	w.write(count-1, 8)
	for i := uint32(0); i < count; i++ {
		fullBook(w, int(r.read(10)))
	}
	w.write(0, 22)
	// floors
	floorCount := r.read(6) + 1
	w.write(floorCount-1, 6)
	for i := uint32(0); i < floorCount; i++ {
		w.write(1, 16)
		partitions := r.read(5)
		w.write(partitions, 5)
		partitionClass := make([]uint32, partitions)
		maxClass := uint32(0)
		for j := uint32(0); j < partitions; j++ {
			pc := r.read(4)
			w.write(pc, 4)
			partitionClass[j] = pc
			if pc > maxClass {
				maxClass = pc
			}
		}
		classDims := make([]uint32, maxClass+1)
		for j := uint32(0); j <= maxClass; j++ {
			dimsLess1 := r.read(3)
			w.write(dimsLess1, 3)
			classDims[j] = dimsLess1 + 1
			subclasses := r.read(2)
			w.write(subclasses, 2)
			if subclasses != 0 {
				w.write(r.read(8), 8) // masterbook
			}
			for k := uint32(0); k < (1 << subclasses); k++ {
				w.write(r.read(8), 8) // subclass_book_plus1
			}
		}
		w.write(r.read(2), 2) // multiplier_less1
		rangebits := r.read(4)
		w.write(rangebits, 4)
		for j := uint32(0); j < partitions; j++ {
			for k := uint32(0); k < classDims[partitionClass[j]]; k++ {
				w.write(r.read(int(rangebits)), int(rangebits))
			}
		}
	}

	// residues
	residueCount := r.read(6) + 1
	w.write(residueCount-1, 6)
	for i := uint32(0); i < residueCount; i++ {
		residueType := r.read(2)
		if residueType > 2 {
			failf("invalid residue type")
		}
		w.write(residueType, 16)
		w.write(r.read(24), 24) // begin
		w.write(r.read(24), 24) // end
		w.write(r.read(24), 24) // partition_size_less1
		classifications := r.read(6) + 1
		w.write(classifications-1, 6)
		w.write(r.read(8), 8) // classbook
		cascade := make([]uint32, classifications)
		for j := uint32(0); j < classifications; j++ {
			low := r.read(3)
			w.write(low, 3)
			bitflag := r.read(1)
			w.write(bitflag, 1)
			high := uint32(0)
			if bitflag != 0 {
				high = r.read(5)
				w.write(high, 5)
			}
			cascade[j] = high*8 + low
		}
		for j := uint32(0); j < classifications; j++ {
			for k := uint32(0); k < 8; k++ {
				if cascade[j]&(1<<k) != 0 {
					w.write(r.read(8), 8) // residue_book
				}
			}
		}
	}

	// mappings
	mappingCount := r.read(6) + 1
	w.write(mappingCount-1, 6)
	couplingBits := ilog(channels - 1)
	for i := uint32(0); i < mappingCount; i++ {
		w.write(0, 16)
		submapsFlag := r.read(1)
		w.write(submapsFlag, 1)
		submaps := uint32(1)
		if submapsFlag != 0 {
			submapsLess1 := r.read(4)
			w.write(submapsLess1, 4)
			submaps = submapsLess1 + 1
		}
		squarePolar := r.read(1)
		w.write(squarePolar, 1)
		if squarePolar != 0 {
			couplingSteps := r.read(8) + 1
			w.write(couplingSteps-1, 8)
			for j := uint32(0); j < couplingSteps; j++ {
				w.write(r.read(couplingBits), couplingBits) // magnitude
				w.write(r.read(couplingBits), couplingBits) // angle
			}
		}
		mappingReserved := r.read(2)
		w.write(mappingReserved, 2) // Wwise keeps this field (ww2ogg copies it through)
		if mappingReserved != 0 {
			failf("mapping reserved nonzero")
		}
		if submaps > 1 {
			for j := uint32(0); j < channels; j++ {
				w.write(r.read(4), 4) // mapping_mux
			}
		}
		for j := uint32(0); j < submaps; j++ {
			w.write(r.read(8), 8) // time_config
			w.write(r.read(8), 8) // floor_number
			w.write(r.read(8), 8) // residue_number
		}
	}

	// modes
	modeCount := r.read(6) + 1
	w.write(modeCount-1, 6)
	modeBlockflag := make([]bool, modeCount)
	modeBits := ilog(modeCount - 1)
	for i := uint32(0); i < modeCount; i++ {
		blockFlag := r.read(1)
		w.write(blockFlag, 1)
		modeBlockflag[i] = blockFlag != 0
		w.write(0, 32)
		w.write(r.read(8), 8) // mapping
	}

	w.putBit(1)

	w.flushByte()
	return append([]byte("\x05vorbis"), w.bytes()...), modeBlockflag, modeBits
}

// One complete packet per page. Wwise audio packets here are smaller than 65025 bytes.
func page(out, p []byte, seq, flags int, g uint64) []byte {
	if len(p) >= 65025 {
		failf("oversize packet")
	}
	start := len(out)
	n := len(p)/255 + 1
	out = append(out, make([]byte, 27+n)...)
	h := out[start:]
	copy(h, "OggS")
	h[5] = byte(flags)
	le.PutUint64(h[6:], g)
	le.PutUint32(h[14:], 1)
	le.PutUint32(h[18:], uint32(seq))
	h[26] = byte(n)
	for j := 0; j < n-1; j++ {
		h[27+j] = 255
	}
	h[26+n] = byte(len(p) % 255)
	out = append(out, p...)
	var crc uint32
	for _, b := range out[start:] {
		crc ^= uint32(b) << 24
		for j := 0; j < 8; j++ {
			if crc>>31 != 0 {
				crc = crc<<1 ^ 0x04c11db7
			} else {
				crc <<= 1
			}
		}
	}
	le.PutUint32(out[start+22:], crc)
	return out
}

// PreviewOgg reconstructs the Vorbis stream from the final Q07 WEM only.
func PreviewOgg(d []byte) (out []byte, err error) {
	defer func() {
		if recover() != nil {
			out = nil
			err = fmt.Errorf("invalid WEM")
		}
	}()
	if len(d) < 86 || len(d) > 32<<20 || string(d[:4]) != "RIFF" || string(d[8:12]) != "WAVE" || int(le.Uint32(d[4:]))+8 != len(d) {
		failf("bad RIFF")
	}
	var f, data []byte
	for i := 12; i+8 <= len(d); {
		n := int(le.Uint32(d[i+4:]))
		chunk := d[i+8 : i+8+n]
		switch string(d[i : i+4]) {
		case "fmt ":
			f = chunk
		case "data":
			data = chunk
		}
		i += 8 + n + n%2
	}
	if len(f) != 66 || le.Uint16(f) != 65535 {
		failf("bad format")
	}
	ch := le.Uint16(f[2:])
	short, long := f[64], f[65]
	rate := le.Uint32(f[4:])
	samples := uint64(le.Uint32(f[24:]))
	if ch < 1 || ch > 2 || short < 6 || long > 13 || short > long || rate < 8000 || rate > 96000 || samples == 0 {
		failf("bad header")
	}
	off := int(le.Uint32(f[40:]))
	i := int(le.Uint32(f[44:]))
	if i != off+2+int(le.Uint16(data[off:])) || i >= len(data) {
		failf("bad setup")
	}
	setup, modes, bits := restoreSetup(data[off+2:i], uint32(ch))
	id := make([]byte, 30)
	copy(id, "\x01vorbis")
	id[11] = byte(ch)
	le.PutUint32(id[12:], rate)
	le.PutUint32(id[20:], le.Uint32(f[8:])*8)
	id[28] = short | long<<4
	id[29] = 1
	out = page(out, id, 0, 2, 0)
	out = page(out, []byte("\x03vorbis\x03\x00\x00\x00Q07\x00\x00\x00\x00\x01"), 1, 0, 0)
	out = page(out, setup, 2, 0, 0)
	var total, prev uint64
	for seq := 3; i < len(data); seq++ {
		if seq > 200000 {
			failf("too many packets")
		}
		n := int(le.Uint16(data[i:]))
		i += 2
		if n == 0 {
			failf("empty packet")
		}
		r := newBitReader(data[i : i+n])
		i += n
		mode := r.read(bits)
		w := newBitWriter()
		w.putBit(0)
		w.write(mode, bits)
		bs := uint64(1) << short
		if modes[mode] {
			bs = 1 << long
			if prev != 0 && prev == 1<<long {
				w.putBit(1)
			} else {
				w.putBit(0)
			}
			if i < len(data) && modes[newBitReader(data[i+2:]).read(bits)] {
				w.putBit(1)
			} else {
				w.putBit(0)
			}
		}
		for r.bitsRead() < n*8 {
			w.putBit(r.getBit())
		}
		w.flushByte()
		if prev != 0 {
			total += (prev + bs) / 4
		}
		prev = bs
		flags := 0
		granule := total
		if i == len(data) {
			flags = 4
			granule = samples
		}
		out = page(out, w.bytes(), seq, flags, granule)
	}
	return out, nil
}
