param([Parameter(Mandatory)][string]$Screenshot)

# Sample a fixed key, independent of which contacts are on the plot or where they moved.
Add-Type -AssemblyName System.Drawing
$picture = [System.Drawing.Bitmap]::new((Resolve-Path -LiteralPath $Screenshot).Path)
try {
    if ($picture.Width -ne 1600 -or $picture.Height -ne 900) {
        throw 'Use a 1600 x 900 MAP capture.'
    }
    $edge = $picture.GetPixel(836, 94)
    $core = $picture.GetPixel(844, 94)
    Write-Output "SHIPS edge green $($edge.G), interior green $($core.G)"
    if ([Math]::Abs($edge.G - 227) -gt 6 -or [Math]::Abs($core.G - 127) -gt 8) {
        throw 'MAP overlay lost the translucent core of the SHIPS icon.'
    }
} finally {
    $picture.Dispose()
}
