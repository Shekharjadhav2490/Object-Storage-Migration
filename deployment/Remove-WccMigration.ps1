[CmdletBinding(SupportsShouldProcess,ConfirmImpact='High')]
param([Parameter(Mandatory)][string]$InstallDirectory)
$ErrorActionPreference='Stop'
$svc=Get-Service -Name WccMigration
if($svc.Status -ne 'Stopped'){throw 'Pause migration, drain tasks and stop service before removal'}
$exe=Join-Path (Resolve-Path -LiteralPath $InstallDirectory).Path 'WccMigration.exe'
if(!(Test-Path -LiteralPath $exe -PathType Leaf)){throw 'Missing WccMigration.exe'}
[xml]$config=Get-Content -LiteralPath (Join-Path (Split-Path -Parent $exe) 'WccMigration.xml') -Raw
$serviceId=$config.SelectSingleNode('/service/id')
if($null -eq $serviceId -or $serviceId.InnerText -cne 'WccMigration'){
 throw 'WinSW configuration must define service ID WccMigration'
}
if($PSCmdlet.ShouldProcess('WccMigration','Uninstall service; retain files and database')){
 & $exe uninstall
 if($LASTEXITCODE -ne 0){throw "WinSW uninstall failed: $LASTEXITCODE"}
}
