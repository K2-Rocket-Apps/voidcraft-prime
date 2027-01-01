[CmdletBinding()]
param(
    [switch] $Smoke,
    [switch] $ControllerTour,
    [ValidateRange(960, 3840)] [int] $Width = 1600,
    [ValidateRange(540, 2160)] [int] $Height = 900
)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..\..')).Path
$world = 'tactical-' + [Guid]::NewGuid().ToString('N').Substring(0, 12)
$game = Join-Path $root "run\$world"
$mode = ($Smoke.IsPresent -or $ControllerTour.IsPresent).ToString().ToLowerInvariant()
$extra = @()
if ($ControllerTour) { $extra += '-PcontrollerTour' }
$java = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin\javac.exe' } else { 'javac.exe' }
if ((& $java -version) -notmatch '^javac 17[.]') {
    throw 'Set JAVA_HOME to a Java 17 JDK for this Minecraft version.'
}

# A separate run directory keeps the player's options, worlds and screenshots intact.
New-Item -Path $game -ItemType Directory | Out-Null
@(
    'onboardAccessibility:false'
    'pauseOnLostFocus:false'
    'guiScale:2'
    $(if ($env:VOIDCRAFT_TACTICAL_RANGE -eq '1') { 'renderDistance:23'; 'simulationDistance:6' } else { 'renderDistance:10' })
    'narrator:0'
    'soundCategory_music:0.0'
    'soundCategory_record:0.0'
    'tutorialStep:none'
) | Set-Content -LiteralPath (Join-Path $game 'options.txt') -Encoding Ascii
if ($env:VOIDCRAFT_TACTICAL_RANGE -eq '1') {
    # The optical feed only sees ships loaded by this isolated integrated server.
    $vs = Join-Path $game 'config\valkyrienskies'
    New-Item -ItemType Directory -Path $vs -Force | Out-Null
    @('shipLoadDistance = 416.0', 'shipUnloadDistance = 480.0') |
        Set-Content -LiteralPath (Join-Path $vs 'vs-core-server.toml') -Encoding Ascii
}
if ($Smoke -and $env:VOIDCRAFT_TACTICAL_REDUCED -eq '1') {
    $config = Join-Path $game 'config'
    New-Item -ItemType Directory -Path $config -Force | Out-Null
    @{
        motionReduced = $true
        flashReduced = $true
        shakeReduced = $true
        volumeScale = 1.0
        colorSafePalette = $false
        textAlternatives = $false
    } | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $config 'voidcraft-accessibility.json') -Encoding Ascii
}
if ($Smoke -and $env:VOIDCRAFT_TACTICAL_CAPTURE -eq '1') {
    $env:ALSOFT_CONF = Join-Path $game 'alsoft.ini'
    $env:ALSOFT_DRIVERS = "wave"
    $audio = (Join-Path $game 'tactical.wav').Replace('\', '/')
    @('[general]', 'channels = stereo', 'sample-type = int16', 'frequency = 48000', '[wave]', "file = $audio") |
        Set-Content -LiteralPath $env:ALSOFT_CONF -Encoding Ascii
}
Write-Host "Tactical playtest files in $game"
Write-Host "Follow $game\logs\latest.log for TACTICALTEST messages."
$join = ""
if ($Smoke -and $env:VOIDCRAFT_TACTICAL_PAIR -eq 'wing') {
    $port = [int] $env:VOIDCRAFT_TACTICAL_PORT
    if ($port -lt 1024 -or $port -gt 65535) { throw 'Invalid local Fleet port' }
    $join = " --username FleetWing --quickPlayMultiplayer 127.0.0.1:$port"
}
Push-Location -LiteralPath $root
try {
    & .\gradlew.bat @extra --console=plain --init-script 'verification/tactical-holo/playtest.init.gradle' `
        "-PtacticalWorld=$world" "-PtacticalSmoke=$mode" '-Dvoidcraft.devCommands=true' `
        '-Dvoidcraft.bridgeDiagnostics=true' runClient "--args=--width $Width --height $Height$join"
    if ($LASTEXITCODE -ne 0) {
        throw "runClient exited with code $LASTEXITCODE."
    }
    if ($ControllerTour) {
        $log = Join-Path $game 'logs/latest.log'
        foreach ($expected in @('PADTEST tablet initial setup complete', 'PADTEST finished 12/12 stops',
                'PADTEST Orders selected Power, verified 13 registered seat bindings',
                'PADTEST disconnected', 'PADTEST flight token=OptionalInt[1]', 'submitted voidcraft:helm.set_intent')) {
            if (-not (Select-String -SimpleMatch -LiteralPath $log -Pattern $expected -Quiet)) {
                throw "Controller tour missed $expected. See $log"
            }
        }
        foreach ($name in @('tablet-setup', 'tablet', 'orders', 'wrist', 'settings', 'conn_seat')) {
            if (-not (Test-Path -LiteralPath (Join-Path $game "screenshots/$name.png") -PathType Leaf)) {
                throw "Missing controller capture $name"
            }
        }
        Write-Host "Controller tour complete. See $game"
        return
    }
    $ready = Join-Path $game 'tactical-ready.txt'
    if (-not (Test-Path -LiteralPath $ready -PathType Leaf)) {
        throw "Tactical did not reach a verified seat and lock. See $game\logs\latest.log"
    }
    Get-Content -LiteralPath $ready
    if ($Smoke -and $env:VOIDCRAFT_TACTICAL_PAIR -in @('host', 'wing')) {
        foreach ($stage in 'confirmed', 'unlinked') {
            if (-not (Test-Path -LiteralPath (Join-Path $game "screenshots/fleet-$stage.png"))) {
                throw "Fleet test missed $stage"
            }
        }
        return
    }
    $expected = @('01-tactical', '02-locked')
    if ($Smoke) {
        $reveals = @(Get-ChildItem -LiteralPath (Join-Path $game 'screenshots') -Filter 'build-*.png')
        if ($reveals.Count -ne 10 -or ($reveals | Where-Object { $_.Length -eq 0 })) {
            throw 'Expected ten nonempty frames of the detailed Tactical reveal.'
        }
        $pick = if ($env:VOIDCRAFT_TACTICAL_ENDURANCE -eq '1' -and $env:VOIDCRAFT_TACTICAL_DISABLE -eq '1') {
            '03-disable'
        } else {
            '03-power'
        }
        $expected += @('blade', $pick, '04-salvo')
        if ($pick -eq '03-disable') {
            $expected += @('disabled-map', 'disabled-3', 'disabled-4', 'disabled-5', 'disabled-6')
        }
        if ($env:VOIDCRAFT_TACTICAL_TIMING -eq '1') {
            $samples = Import-Csv -Delimiter "`t" -LiteralPath (Join-Path $game 'render-times.tsv')
            foreach ($stage in 'REVEALING', 'ANSWER') {
                if (@($samples | Where-Object { $_.phase -eq $stage }).Count -lt 2) {
                    throw "Insufficient render samples for $stage"
                }
            }
        }
        if ($env:VOIDCRAFT_TACTICAL_ENDURANCE -ne '1') {
            $expected += @('page-2', 'page-3', 'page-4', 'page-5', 'page-6')
        }
    }
    foreach ($name in $expected) {
        $png = Get-Item -LiteralPath (Join-Path $game "screenshots\$name.png")
        if ($png.Length -eq 0) {
            throw "Empty screenshot at $($png.FullName)"
        }
    }
    Write-Host "Screenshots in $game\screenshots"
} finally {
    Pop-Location
}
