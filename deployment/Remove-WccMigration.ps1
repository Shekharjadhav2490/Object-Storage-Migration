[CmdletBinding(SupportsShouldProcess,ConfirmImpact='High')]
param([Parameter(Mandatory)][string]$InstallDirectory)
$ErrorActionPreference='Stop'
$svc=Get-Service -Name WccMigration
if($svc.Status -ne 'Stopped'){throw 'Pause migration, drain tasks and stop service before removal'}
$exe=Join-Path (Resolve-Path -LiteralPath $InstallDirectory).Path 'WccMigration.exe'
if($PSCmdlet.ShouldProcess('WccMigration','Uninstall service; retain files and database')){
 & $exe uninstall
 if($LASTEXITCODE -ne 0){throw "WinSW uninstall failed: $LASTEXITCODE"}
}
