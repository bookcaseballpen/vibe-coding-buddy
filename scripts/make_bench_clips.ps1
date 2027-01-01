# Makes the fixed benchmark clips for the TinyASR debug screen (docs/benchmarks): each sentence of
# scripts/bench_sentences.json spoken by a Windows voice (Huihui zh-CN for Chinese and mixed, Zira en-US for English)
# as 16 kHz mono 16-bit WAV, with its text beside it (name.txt, UTF-8), plus one 3 s clip of faint noise. Synthetic
# speech only: no recordings of anyone. The clips stay local (*.wav is git-ignored); push them to the phone as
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
    $synth.Speak($c.text)
    $synth.Dispose()
    [System.IO.File]::WriteAllText((Join-Path $OutDir ($c.name + '.txt')), $c.text, $utf8)
}

# 3 s of faint white noise (about -60 dBFS): the gate must send nothing. Written by hand as a 44-byte-header WAV.
$n = 48000
$rng = New-Object System.Random(7)
$ms = New-Object System.IO.MemoryStream
$w = New-Object System.IO.BinaryWriter($ms)
$w.Write([Text.Encoding]::ASCII.GetBytes('RIFF')); $w.Write([int](36 + 2 * $n)); $w.Write([Text.Encoding]::ASCII.GetBytes('WAVE'))
$w.Write([Text.Encoding]::ASCII.GetBytes('fmt ')); $w.Write([int]16); $w.Write([int16]1); $w.Write([int16]1)
$w.Write([int]16000); $w.Write([int]32000); $w.Write([int16]2); $w.Write([int16]16)
$w.Write([Text.Encoding]::ASCII.GetBytes('data')); $w.Write([int](2 * $n))
for ($i = 0; $i -lt $n; $i++) { $w.Write([int16]($rng.Next(-33, 34))) }
$w.Flush()
[System.IO.File]::WriteAllBytes((Join-Path $OutDir 'noise-01.wav'), $ms.ToArray())
[System.IO.File]::WriteAllText((Join-Path $OutDir 'noise-01.txt'), '', $utf8)
Write-Output "$(@($clips).Count + 1) clips -> $OutDir"
