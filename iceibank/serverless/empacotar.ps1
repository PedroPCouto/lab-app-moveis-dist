$ErrorActionPreference = 'Stop'
$RAIZ = $PSScriptRoot
$SAIDA = Join-Path $RAIZ 'build'
New-Item -ItemType Directory -Force -Path $SAIDA | Out-Null
foreach ($funcao in 'gerar-comprovante', 'consultar-comprovante') {
  $destino = Join-Path $SAIDA "$funcao.zip"
  Compress-Archive -Path (Join-Path $RAIZ "$funcao\index.mjs") -DestinationPath $destino -Force
  Write-Host "Empacotada: $destino"
}
