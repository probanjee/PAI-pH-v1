$ErrorActionPreference = 'Stop'
$project = $PSScriptRoot
$python = Join-Path $project '.venv\Scripts\pythonw.exe'
$launcher = Join-Path $project 'PAI.pyw'
$icon = Join-Path $project 'config\pai.ico'
foreach ($file in @($python, $launcher, $icon)) {
    if (-not (Test-Path -LiteralPath $file -PathType Leaf)) {
        throw "Missing required file: $file"
    }
}
$desktop = [Environment]::GetFolderPath('DesktopDirectory')
$destination = Join-Path $desktop 'PAI.lnk'
if (Test-Path -LiteralPath $destination) {
    throw "A PAI desktop shortcut already exists at $destination."
}
$shell = New-Object -ComObject WScript.Shell
$shortcut = $shell.CreateShortcut($destination)
$shortcut.TargetPath = $python
$shortcut.Arguments = '"' + $launcher + '"'
$shortcut.WorkingDirectory = $project
$shortcut.IconLocation = $icon + ',0'
$shortcut.Description = 'Launch Practical Assistant Inside'
$shortcut.Save()
Write-Output "Created $destination"
