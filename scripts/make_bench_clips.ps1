# Makes the fixed benchmark clips for the TinyASR debug screen (docs/benchmarks): each sentence of
# scripts/bench_sentences.json spoken by a Windows voice (Huihui zh-CN for Chinese and mixed, Zira en-US for English)
# as 16 kHz mono 16-bit WAV, with its reference text beside it (name.txt, UTF-8; an entry's optional "say" is what the
# voice reads when the reference is written differently, e.g. digits), plus four non-speech clips that must be blocked:
# faint white noise, louder white noise, digital silence and a fan-like hum, and keyboard-like clicks. Synthetic
# speech and noise only: no recordings of anyone. The clips stay local (*.wav is git-ignored); push them to the phone as
# docs/benchmarks/2027-01-mi11lite.md shows. This file is ASCII on purpose (Windows PowerShell 5.1 reads it as ANSI).
#
#   powershell -NoProfile -File scripts/make_bench_clips.ps1 -OutDir <empty folder outside the repo>
param([Parameter(Mandatory = $true)][string]$OutDir)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Speech

$utf8 = New-Object System.Text.UTF8Encoding($false)
$clips = [System.IO.File]::ReadAllText((Join-Path $PSScriptRoot 'bench_sentences.json'), $utf8) | ConvertFrom-Json
$voices = @{ zh = 'Microsoft Huihui Desktop'; en = 'Microsoft Zira Desktop' }
$format = New-Object System.Speech.AudioFormat.SpeechAudioFormatInfo(16000, [System.Speech.AudioFormat.AudioBitsPerSample]::Sixteen, [System.Speech.AudioFormat.AudioChannel]::Mono)
New-Item -ItemType Directory -Force $OutDir | Out-Null

foreach ($c in $clips) {
    $synth = New-Object System.Speech.Synthesis.SpeechSynthesizer
    $synth.SelectVoice($voices[$c.voice])
    $synth.SetOutputToWaveFile((Join-Path $OutDir ($c.name + '.wav')), $format)
    if ($c.say) { $synth.Speak($c.say) } else { $synth.Speak($c.text) }
    $synth.Dispose()
    [System.IO.File]::WriteAllText((Join-Path $OutDir ($c.name + '.txt')), $c.text, $utf8)
}

# A 16 kHz mono 16-bit WAV written by hand (44-byte header) from an array of int16 samples; its reference text is empty.
function Write-Clip([string]$name, [int16[]]$samples) {
    $ms = New-Object System.IO.MemoryStream
    $w = New-Object System.IO.BinaryWriter($ms)
    $w.Write([Text.Encoding]::ASCII.GetBytes('RIFF')); $w.Write([int](36 + 2 * $samples.Length)); $w.Write([Text.Encoding]::ASCII.GetBytes('WAVE'))
    $w.Write([Text.Encoding]::ASCII.GetBytes('fmt ')); $w.Write([int]16); $w.Write([int16]1); $w.Write([int16]1)
    $w.Write([int]16000); $w.Write([int]32000); $w.Write([int16]2); $w.Write([int16]16)
    $w.Write([Text.Encoding]::ASCII.GetBytes('data')); $w.Write([int](2 * $samples.Length))
    foreach ($s in $samples) { $w.Write($s) }
    $w.Flush()
    [System.IO.File]::WriteAllBytes((Join-Path $OutDir ($name + '.wav')), $ms.ToArray())
    [System.IO.File]::WriteAllText((Join-Path $OutDir ($name + '.txt')), '', $utf8)
}

$n = 48000 # 3 s each, seeded so the clips are the same every time
$rng = New-Object System.Random(7)
# noise-01: about -60 dBFS white noise
$a = New-Object 'int16[]' $n
for ($i = 0; $i -lt $n; $i++) { $a[$i] = [int16]($rng.Next(-33, 34)) }
Write-Clip 'noise-01' $a
# noise-02: about -30 dBFS white noise
$a = New-Object 'int16[]' $n
for ($i = 0; $i -lt $n; $i++) { $a[$i] = [int16]($rng.Next(-1000, 1001)) }
Write-Clip 'noise-02' $a
# silence-01: digital silence
Write-Clip 'silence-01' (New-Object 'int16[]' $n)
# hum-01: 100 Hz hum with harmonics (fan / air conditioner) at about -35 dBFS plus faint noise
$a = New-Object 'int16[]' $n
for ($i = 0; $i -lt $n; $i++) {
    $t = $i / 16000.0
    $v = 500 * [Math]::Sin(2 * [Math]::PI * 100 * $t) + 300 * [Math]::Sin(2 * [Math]::PI * 200 * $t) + 150 * [Math]::Sin(2 * [Math]::PI * 300 * $t)
    $a[$i] = [int16]($v + $rng.Next(-20, 21))
}
Write-Clip 'hum-01' $a
# click-01: keyboard-like clicks, a 15 ms burst of noise every 250 ms at about -12 dBFS over faint noise
$a = New-Object 'int16[]' $n
for ($i = 0; $i -lt $n; $i++) {
    $burst = ($i % 4000) -lt 240
    $a[$i] = if ($burst) { [int16]($rng.Next(-8000, 8001)) } else { [int16]($rng.Next(-20, 21)) }
}
Write-Clip 'click-01' $a
Write-Output "$(@($clips).Count + 5) clips -> $OutDir"
