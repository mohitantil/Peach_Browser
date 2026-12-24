# Local Docker bind mount. Keep the generated instance secret out of Git.
$ErrorActionPreference = 'Stop'
$settings = Join-Path $PSScriptRoot 'settings.yml'
if (Test-Path -LiteralPath $settings -PathType Leaf) {
    Write-Output 'Keeping existing settings.yml'
    return
}
if (Test-Path -LiteralPath $settings -PathType Container) {
    $item = Get-Item -LiteralPath $settings -Force
    if (($item.Attributes -band [IO.FileAttributes]::ReparsePoint) -or
        (Get-ChildItem -LiteralPath $settings -Force | Select-Object -First 1)) {
        throw 'Expected a file or an empty Docker-created directory at settings.yml.'
    }
    Rename-Item -LiteralPath $settings -NewName 'settings.yml.empty-directory'
}
$bytes = New-Object byte[] 32
$generator = [Security.Cryptography.RandomNumberGenerator]::Create()
try { $generator.GetBytes($bytes) } finally { $generator.Dispose() }
$config = @"
use_default_settings: true
server:
  secret_key: "$([Convert]::ToBase64String($bytes))"
  bind_address: "0.0.0.0"
  port: 8080
  method: GET
search:
  formats: [html, json]
"@
New-Item -ItemType File -Path $settings -Value $config | Out-Null
