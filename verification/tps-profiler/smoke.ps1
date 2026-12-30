$ErrorActionPreference = 'Stop'
$world = 'profiler-' + [guid]::NewGuid().ToString('N').Substring(0, 12)
$game = Join-Path 'run' $world
New-Item -Path $game -ItemType Directory | Out-Null
@(
    'onboardAccessibility:false'
    'pauseOnLostFocus:false'
    'guiScale:2'
    'renderDistance:8'
    'simulationDistance:6'
    'maxFps:35'
    'narrator:0'
    'soundCategory_master:0.0'
    'tutorialStep:none'
) | Set-Content -LiteralPath (Join-Path $game 'options.txt') -Encoding Ascii
Write-Host "Profiler test in $game"
& .\gradlew.bat --daemon --console=plain --max-workers=2 --init-script 'verification/tps-profiler/playtest.init.gradle' `
    "-PprofilerWorld=$world" '-Dvoidcraft.devCommands=true' runClient '--args=--width 1280 --height 800'
if ($LASTEXITCODE -ne 0 -or !(Test-Path (Join-Path $game 'tps-pass.txt'))) {
    throw "Profiler smoke did not complete in $game"
}
