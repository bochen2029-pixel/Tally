# Generate synthetic speech for instrumentation on Windows. No microphone
# recording or API connection is needed. Never commit the generated clips.
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Speech
$assets = Join-Path (Split-Path -Parent $PSScriptRoot) 'app/src/androidTest/assets'
New-Item -ItemType Directory -Path $assets -Force | Out-Null
$speaker = New-Object System.Speech.Synthesis.SpeechSynthesizer
$format = New-Object System.Speech.AudioFormat.SpeechAudioFormatInfo -ArgumentList 16000,([System.Speech.AudioFormat.AudioBitsPerSample]::Sixteen),([System.Speech.AudioFormat.AudioChannel]::Mono)
$prompts = [ordered]@{
    'Hey_Tally'       = 'Hey Tally.'
    'Hi_Tally'        = 'Hi Tally.'
    'Hey_Tallynow'    = 'Hey Tally, how is your day?'
    'Hi_Tallylong'    = 'Hi Tally, can you tell me the time?'
    'Can_you_long'    = 'Can you pass the butter?'
    'Hello_thlong'    = 'Hello there, how was your day?'
    'Hey_Tomlong'     = 'Hey Tom, how is your day?'
    'Today_is_Sunday' = 'Today is Sunday.'
}

function Write-TallyPcmFile([string]$Path, [byte[]]$Samples) {
    # The fixture reader expects a 44-byte PCM header followed by mono PCM16.
    $file = [System.IO.File]::Open($Path, [System.IO.FileMode]::CreateNew)
    $wav = New-Object System.IO.BinaryWriter -ArgumentList $file
    try {
        $wav.Write([Text.Encoding]::ASCII.GetBytes('RIFF'))
        $wav.Write([int](36 + $Samples.Length))
        $wav.Write([Text.Encoding]::ASCII.GetBytes('WAVEfmt '))
        $wav.Write([int]16)
        $wav.Write([int16]1)
        $wav.Write([int16]1)
        $wav.Write([int]16000)
        $wav.Write([int]32000)
        $wav.Write([int16]2)
        $wav.Write([int16]16)
        $wav.Write([Text.Encoding]::ASCII.GetBytes('data'))
        $wav.Write([int]$Samples.Length)
        $wav.Write($Samples)
    } finally {
        $wav.Dispose()
    }
}

try {
    $voiceNames = $speaker.GetInstalledVoices().VoiceInfo | Where-Object { $_.Culture.Name -eq 'en-US' } | Select-Object -ExpandProperty Name
    if (-not $voiceNames) { throw 'Install an en-US desktop voice to create the optional instrumentation fixtures.' }
    $voices = [ordered]@{ Z = @($voiceNames)[0] }
    if ($voiceNames -contains 'Microsoft Zira Desktop') { $voices.Z = 'Microsoft Zira Desktop' }
    if ($voiceNames -contains 'Microsoft David Desktop' -and $voices.Z -ne 'Microsoft David Desktop') {
        $voices.D = 'Microsoft David Desktop'
    }
    foreach ($voice in $voices.Keys) {
        $speaker.SelectVoice($voices[$voice])
        $speaker.Rate = 0
        foreach ($name in $prompts.Keys) {
            $path = Join-Path $assets "$voice-$name.wav"
            if (Test-Path -LiteralPath $path) { continue }
            $pcm = New-Object System.IO.MemoryStream
            try {
                $speaker.SetOutputToAudioStream($pcm, $format)
                $speaker.Speak($prompts[$name])
                $speaker.SetOutputToNull()
                Write-TallyPcmFile -Path $path -Samples $pcm.ToArray()
            } finally {
                $pcm.Dispose()
            }
        }
    }
    Write-Output "Audio fixtures are available in $assets."
} finally {
    $speaker.Dispose()
}
