[CmdletBinding()]
param(
    [string]$OutputDirectory = (Join-Path $PWD "Shraddha-Priyamvada-Hindi-Voice-Pack"),
    [switch]$SkipDownload
)

$ErrorActionPreference = "Stop"
$archiveUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-hi_IN-priyamvada-medium.tar.bz2"
$work = Join-Path $env:TEMP ("shraddha-priyamvada-" + [guid]::NewGuid().ToString("N"))
$archive = Join-Path $work "voice.tar.bz2"
$extract = Join-Path $work "extract"
New-Item -ItemType Directory -Force -Path $work, $extract | Out-Null

try {
    if (-not $SkipDownload) {
        Write-Host "Downloading official sherpa-onnx Priyamvada Hindi model archive..."
        Invoke-WebRequest -Uri $archiveUrl -OutFile $archive
    } else {
        throw "-SkipDownload is not supported yet; use the official archive download."
    }

    Write-Host "Extracting archive..."
    & tar.exe -xjf $archive -C $extract
    if ($LASTEXITCODE -ne 0) { throw "tar extraction failed with exit code $LASTEXITCODE" }

    $model = Get-ChildItem -Path $extract -Filter "hi_IN-priyamvada-medium.onnx" -File -Recurse | Select-Object -First 1
    if (-not $model) { throw "The archive did not contain hi_IN-priyamvada-medium.onnx." }
    $modelDir = $model.Directory.FullName
    $metadata = Join-Path $modelDir "hi_IN-priyamvada-medium.onnx.json"
    $tokens = Join-Path $modelDir "tokens.txt"
    $espeak = Join-Path $modelDir "espeak-ng-data"
    if (-not (Test-Path $metadata -PathType Leaf)) { throw "Missing model JSON metadata." }
    if (-not (Test-Path $tokens -PathType Leaf)) { throw "Missing tokens.txt." }
    if (-not (Test-Path $espeak -PathType Container)) { throw "Missing espeak-ng-data directory." }

    New-Item -ItemType Directory -Force -Path $OutputDirectory | Out-Null
    Copy-Item $model.FullName (Join-Path $OutputDirectory "model.onnx") -Force
    Copy-Item $metadata (Join-Path $OutputDirectory "model.onnx.json") -Force
    Copy-Item $tokens (Join-Path $OutputDirectory "tokens.txt") -Force
    if (Test-Path (Join-Path $OutputDirectory "espeak-ng-data")) {
        Remove-Item (Join-Path $OutputDirectory "espeak-ng-data") -Recurse -Force
    }
    Copy-Item $espeak (Join-Path $OutputDirectory "espeak-ng-data") -Recurse -Force

    $modelCard = Get-ChildItem -Path $extract -Filter "MODEL_CARD" -File -Recurse | Select-Object -First 1
    if ($modelCard) {
        Copy-Item $modelCard.FullName (Join-Path $OutputDirectory "MODEL_CARD.source") -Force
    }

    $licenseText = @'
Priyamvada Hindi Piper voice model — source and licensing notice

Model source:
https://huggingface.co/rhasspy/piper-voices/tree/main/hi/hi_IN/priyamvada/medium

Sherpa-ONNX converted model source:
https://github.com/k2-fsa/sherpa-onnx/releases/tag/tts-models

The upstream model card identifies the training dataset license as
Creative Commons Attribution-NonCommercial-ShareAlike 4.0 International
(CC BY-NC-SA 4.0): https://creativecommons.org/licenses/by-nc-sa/4.0/

IMPORTANT:
The model card's dataset-license statement does not, by itself, conclusively
establish the license for the trained ONNX weights, the speaker's consent,
or the terms for generated audio. Those points must not be represented as
independently verified by this preparation script. Review the upstream model
card and obtain any permission needed for your intended use. This pack is
prepared for private, non-commercial evaluation only. Do not redistribute it
or use it commercially unless the applicable rights are independently clear.

This notice is not a replacement for the upstream model card or legal advice.
'@
    Set-Content -Path (Join-Path $OutputDirectory "LICENSE") -Value $licenseText -Encoding UTF8

    $confirm = Read-Host "Have you reviewed the upstream model card and confirmed you are authorized to use this model privately and non-commercially? Type YES to continue"
    if ($confirm -cne "YES") {
        throw "User did not confirm authorized use. No import manifest was created."
    }

    $files = @{}
    Get-ChildItem -Path $OutputDirectory -File -Recurse |
        Where-Object { $_.Name -ne "voice-pack.json" } |
        Sort-Object { $_.FullName } |
        ForEach-Object {
            $relative = $_.FullName.Substring($OutputDirectory.TrimEnd('\').Length + 1).Replace('\','/')
            $files[$relative] = (Get-FileHash -Path $_.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
        }

    $manifest = [ordered]@{
        voice_name = "Shraddha"
        language = "hi"
        authorized_use = $true
        license = "CC-BY-NC-SA-4.0 dataset provenance; ONNX weight license not independently verified"
        source = $archiveUrl
        files = $files
    } | ConvertTo-Json -Depth 8

    Set-Content -Path (Join-Path $OutputDirectory "voice-pack.json") -Value $manifest -Encoding UTF8
    Write-Host ""
    Write-Host "Voice pack prepared: $OutputDirectory"
    Write-Host "Model size: $([math]::Round((Get-Item (Join-Path $OutputDirectory 'model.onnx')).Length / 1MB, 1)) MB"
    Write-Host "Copy this whole folder to the OPPO phone, then Voice > Import Hindi Voice Pack."
    Write-Host "This script prepares files only; it does not install or test audio on the phone."
}
finally {
    if (Test-Path $work) { Remove-Item $work -Recurse -Force -ErrorAction SilentlyContinue }
}
