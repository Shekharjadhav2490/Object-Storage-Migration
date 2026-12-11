# Run elevated after approved WinSW and jar are staged.
[CmdletBinding(SupportsShouldProcess)]
param([Parameter(Mandatory)][string]$InstallDirectory)
$ErrorActionPreference='Stop'
$root=(Resolve-Path -LiteralPath $InstallDirectory).Path
$exe=Join-Path $root 'WccMigration.exe'
foreach($name in @('WccMigration.exe','WccMigration.xml','migration.jar')){
 if(!(Test-Path -LiteralPath (Join-Path $root $name) -PathType Leaf)){throw "Missing $name"}
}
$xmlPath=Join-Path $root 'WccMigration.xml'
[xml]$config=Get-Content -LiteralPath $xmlPath -Raw
$serviceId=$config.SelectSingleNode('/service/id')
if($null -eq $serviceId -or $serviceId.InnerText -cne 'WccMigration'){
 throw 'WinSW configuration must define service ID WccMigration'
}
if(Get-Service -Name WccMigration -ErrorAction SilentlyContinue){throw 'Service already exists'}
if($PSCmdlet.ShouldProcess($root,'Install Windows service (does not start)')){
 & $exe install
 if($LASTEXITCODE -ne 0){throw "WinSW install failed: $LASTEXITCODE"}
 Write-Host 'Installed. Configure approved service identity and secrets before starting.'
}
