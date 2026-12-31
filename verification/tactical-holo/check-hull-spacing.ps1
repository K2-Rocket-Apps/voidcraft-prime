param([Parameter(Mandatory)][string]$Screenshot)

# Compare the locked, fully charged Strake card in the 1600 x 900 reference and Fabric captures.
Add-Type -AssemblyName System.Drawing
$picture = [System.Drawing.Bitmap]::new((Resolve-Path -LiteralPath $Screenshot).Path)
try {
    if ($picture.Width -ne 1600 -or $picture.Height -ne 900) {
        throw 'Use a 1600 x 900 TARGET capture.'
    }
    $bar = @()
    $text = @()
    foreach ($x in 110..370) {
        foreach ($y in 217..237) {
            $pixel = $picture.GetPixel($x, $y)
            if ($pixel.G -gt 160 -and $pixel.G - $pixel.R -gt 40) {
                $bar += $x
            }
            if ($pixel.R -gt 205 -and $pixel.G -gt 205 -and $pixel.B -gt 205) {
                $text += $x
            }
        }
    }
    if (!$bar -or !$text) {
        throw 'Missing the hull gauge or its reading.'
    }
    # The moving white cap belongs to the meter. Leave at least 8 px after it.
    $digits = @($text | Where-Object { $_ -gt $bar[-1] + 5 })
    $gap = $digits[0] - $bar[-1] - 5
    Write-Output "Meter starts at $($bar[0]), cap ends at $($bar[-1] + 5), reading starts at $($digits[0])"
    if ($gap -lt 8 -or [Math]::Abs($bar[0] - 125) -gt 2) {
        throw "Hull card alignment differs from reference. Gap is $gap px."
    }
} finally {
    $picture.Dispose()
}
