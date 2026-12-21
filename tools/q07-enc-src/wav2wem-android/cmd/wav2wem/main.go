// SPDX-License-Identifier: GPL-2.0-or-later
// Q07 Android OGG-only frontend.
package main

import (
	"github.com/pas2k/wav2wem"
	"os"
)

func fail(e error) {
	if e != nil {
		println(e.Error())
		os.Exit(1)
	}
}
func main() {
	a := os.Args
	if len(a) == 4 && a[1] == "--preview" {
		data, e := os.ReadFile(a[2])
		fail(e)
		ogg, e := wav2wem.PreviewOgg(data)
		fail(e)
		fail(os.WriteFile(a[3], ogg, 0600))
		return
	}
	if len(a) != 4 {
		println("wav2wem input.ogg -o output.wem")
		os.Exit(2)
	}
	src, dst := a[1], a[3]
	if a[1] == "-o" {
		src, dst = a[3], a[2]
	} else if a[2] != "-o" {
		os.Exit(2)
	}
	ogg, e := os.ReadFile(src)
	fail(e)
	wem, e := wav2wem.BuildWem(ogg, wav2wem.Options{IncludeHash: true})
	fail(e)
	fail(os.WriteFile(dst, wem, 0644))
}
