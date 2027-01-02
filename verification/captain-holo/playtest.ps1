<#
.SYNOPSIS
Sits at the Endeavour's Captain's console in a real client and photographs it. README.md says what the pictures prove.
#>
[CmdletBinding()]
param(
    [ValidateSet('classic', 'holo')] [string] $Layout = 'holo',
    [string] $Steps = (Join-Path $PSScriptRoot 'tour.txt'),
    [switch] $Live,
    [switch] $Reduced,
    [switch] $ReducedFlash,
    [ValidateRange(640, 3840)] [int] $Width = 1600,
    [ValidateRange(360, 2160)] [int] $Height = 900,
    [ValidateRange(1, 6)] [int] $GuiScale = 2
)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..\..')).Path
$world = 'captain-' + [Guid]::NewGuid().ToString('N').Substring(0, 12)
$game = Join-Path $root "run\$world"
$java = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin\javac.exe' } else { 'javac.exe' }
if ((& $java -version) -notmatch '^javac 17[.]') {
    throw 'Set JAVA_HOME to a Java 17 JDK for this Minecraft version.'
}

# A separate run directory keeps the player's options, worlds and screenshots intact.
New-Item -Path $game -ItemType Directory | Out-Null
@(
    'onboardAccessibility:false'
    'pauseOnLostFocus:false'
    "guiScale:$GuiScale"
    'renderDistance:8'
    'narrator:0'
    'soundCategory_master:0.0'
    'tutorialStep:none'
) | Set-Content -LiteralPath (Join-Path $game 'options.txt') -Encoding Ascii
Copy-Item -LiteralPath $Steps -Destination (Join-Path $game 'steps.txt')
if ($Reduced -or $ReducedFlash) {
    $config = Join-Path $game 'config'
    New-Item -ItemType Directory -Path $config -Force | Out-Null
    @{
        motionReduced = $Reduced.IsPresent
        flashReduced = $true
        shakeReduced = $Reduced.IsPresent
        volumeScale = 1.0
        colorSafePalette = $false
        textAlternatives = $false
    } | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $config 'voidcraft-accessibility.json') -Encoding Ascii
}
Write-Host "Captain playtest files in $game"
Push-Location -LiteralPath $root
try {
    & .\gradlew.bat --console=plain --init-script 'verification/captain-holo/playtest.init.gradle' `
        "-PcaptainWorld=$world" "-PcaptainLayout=$Layout" "-PcaptainLive=$($Live.IsPresent.ToString().ToLowerInvariant())" `
        '-Dvoidcraft.devCommands=true' '-Dvoidcraft.bridgeDiagnostics=true' runClient `
        "--args=--width $Width --height $Height"
    if ($LASTEXITCODE -ne 0) {
        throw "runClient exited with code $LASTEXITCODE."
    }
    foreach ($line in Get-Content -LiteralPath (Join-Path $game 'steps.txt')) {
        if ($line -match '^shot (\S+)') {
            $png = Get-Item -LiteralPath (Join-Path $game "screenshots\$($Matches[1]).png")
            if ($png.Length -eq 0) {
                throw "Empty picture at $($png.FullName)"
            }
        }
    }
    Write-Host "Pictures in $game\screenshots"
} finally {
    Pop-Location
}
