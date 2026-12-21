# Q07 ARM64 音效工具

正式打包输入在 carapp/src/main/jniLibs/arm64-v8a，调试副本在 tools/q07-enc-android/bin。两处必须使用相同字节。不要从 build 临时目录取旧版覆盖。

wav2wem-android 基于 github.com/pas2k/wav2wem，保留原有 WEM 封装与 aoTuV 码表。修改版去掉 Windows 编码器、批量参数和直接 WAV 转码，仅供上游 aotuv_enc 生成 OGG 后使用。命令为 wav2wem input.ogg -o output.wem。原许可及第三方声明随源码提供。

在 PowerShell 中使用 Go 1.23.9，进入 wav2wem-android 后执行以下命令。编译后可用 Get-FileHash 确认两个位置一致。

```powershell
$env:GOOS='android'
$env:GOARCH='arm64'
$env:CGO_ENABLED='0'
go build -buildvcs=false -trimpath -ldflags '-s -w' -o ../../q07-enc-android/bin/wav2wem ./cmd/wav2wem
if ($LASTEXITCODE -ne 0) { throw 'Build failed' }
Copy-Item ../../q07-enc-android/bin/wav2wem ../../../carapp/src/main/jniLibs/arm64-v8a/libwav2wem.so -Force
```

aotuv_enc 为原 ARM64 可执行文件去除调试段及符号后的版本。保留运行段，未重编编码逻辑。仓库内以已精简的二进制为准。验证样本在 wav2wem-android/testdata。音频一致性须单独验证。
`wav2wem --preview input.wem output.ogg` 直接从本项目生成的 WEM 重建 Vorbis 流，试听不依赖原始 MP3 或 WAV。更新时需同步替换宿主内的 ARM64 工具。
