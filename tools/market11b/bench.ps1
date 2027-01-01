param([ValidateSet('start','ide','stop','test','check','smoke','learning','failure','verify12','stock')][string]$Action='start',
      [string]$PgBin, [string]$Playwright, [string]$NodeDir, [string]$GradleHome, [switch]$Lot12B)
$ErrorActionPreference='Stop'
if (!(Get-Command python.exe -ErrorAction SilentlyContinue)) { throw 'Python 3.11+ required' }
$scope = if ($Lot12B) { '12b' } else { '11b' }
& python.exe -u "$PSScriptRoot/bench.py" $Action "pg=$PgBin" "pw=$Playwright" "node=$NodeDir" "gradle=$GradleHome" "scope=$scope"
exit $LASTEXITCODE
