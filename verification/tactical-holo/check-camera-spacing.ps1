param([Parameter(Mandatory)][string]$Screenshot)

# A live CAMERA frame with a readable, green hull band. Sample the meter origin,
# never its length, so the real hull value need not match the demo's.
Add-Type -AssemblyName System.Drawing
$picture = [System.Drawing.Bitmap]::new((Resolve-Path -LiteralPath $Screenshot).Path)
try {
    if ($picture.Width -ne 1600 -or $picture.Height -ne 900) {
        throw 'Use a 1600 x 900 CAMERA capture.'
    }
    $starts = @(1290..1310 | Where-Object { $picture.GetPixel($_, 274).G -gt 170 })
    $rows = @(265..286 | Where-Object { $picture.GetPixel(1320, $_).G -gt 170 })
    # The cyan corner is one continuous line. Check many slices to exclude stars.
    $spread = @(125..151 | ForEach-Object {
        $y = $_
        $bg = $picture.GetPixel(24, $y).G
        @(9..22 | Where-Object { $picture.GetPixel($_, $y).G -gt $bg + 15 }).Count
    } | Sort-Object)
    Write-Output "Hull meter at $($starts[0]),$($rows[0]). Median corner width $($spread[13]) px."
    if (!$starts -or !$rows -or [Math]::Abs($starts[0] - 1299) -gt 1 -or
            [Math]::Abs($rows[0] - 269) -gt 1 -or $spread[13] -notin 2,3,4) {
        throw 'CAMERA meter or reticle differs from the bridge reference.'
    }
} finally {
    $picture.Dispose()
}
