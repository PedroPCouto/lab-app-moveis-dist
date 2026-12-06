param(
  [Parameter(Position = 0)][string]$Acao = 'ajuda',
  [Parameter(Position = 1)][int[]]$Agencias = @(0, 1, 2),
  [string]$Falha,
  [string]$JavaHome = $env:JAVA_HOME
)

$ErrorActionPreference = 'Stop'
$RAIZ = Split-Path $PSScriptRoot -Parent
$DIR_AGENCIA = Join-Path $RAIZ 'agencia'
$JAR = Join-Path $DIR_AGENCIA 'target\iceibank-0.0.1-SNAPSHOT.jar'
$DADOS = Join-Path $DIR_AGENCIA 'data'

function Url([int]$id) { "http://localhost:$(4000 + $id)" }

function ValorDoArquivo([string]$arquivo, [string]$chave) {
  if (-not (Test-Path $arquivo)) { return $null }
  $linha = Get-Content $arquivo | Where-Object { $_ -match "^$chave=" } | Select-Object -First 1
  if ($linha) { return $linha.Substring($chave.Length + 1).Trim() }
  return $null
}

function TokenInterno {
  if ($env:TOKEN_INTERNO) { return $env:TOKEN_INTERNO }
  $token = ValorDoArquivo (Join-Path $RAIZ '.env') 'TOKEN_INTERNO'
  if ($token) { return $token }
  return 'troque-este-segredo'
}

function RabbitUrl {
  if ($env:RABBITMQ_URL) { return $env:RABBITMQ_URL }
  $url = ValorDoArquivo (Join-Path $RAIZ '.env.local') 'RABBITMQ_URL'
  if ($url) { return $url }
  return 'amqp://localhost:5672'
}

function Java {
  if (-not $JavaHome) {
    $candidato = Get-ChildItem "$env:LOCALAPPDATA\AndroidDev" -Directory -Filter 'jdk-25*' -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($candidato) { $script:JavaHome = $candidato.FullName }
  }
  if ($JavaHome) { return (Join-Path $JavaHome 'bin\java.exe') }
  return 'java'
}

function NoAr([int]$id) {
  try { Invoke-RestMethod -Uri "$(Url $id)/saude" -TimeoutSec 2 | Out-Null; return $true } catch { return $false }
}

function Esperar([scriptblock]$condicao, [string]$descricao, [int]$segundos = 90) {
  $fim = (Get-Date).AddSeconds($segundos)
  while ((Get-Date) -lt $fim) {
    if (& $condicao) { return }
    Start-Sleep -Milliseconds 500
  }
  throw "Tempo esgotado esperando: $descricao"
}

function SubirProcesso([int]$id) {
  if (-not (Test-Path $JAR)) { throw "Jar nao encontrado: $JAR. Rode: cd agencia; .\mvnw package -DskipTests" }
  New-Item -ItemType Directory -Force -Path $DADOS | Out-Null
  $env:AGENCIA_ID = "$id"
  $env:TOKEN_INTERNO = TokenInterno
  $env:RABBITMQ_URL = RabbitUrl
  $env:DATA_DIR = $DADOS
  $env:FALHA_2PC = if ($Falha) { $Falha } else { [Environment]::GetEnvironmentVariable("FALHA_2PC_$id") }
  $saida = Join-Path $DADOS "agencia-$id.out"
  $erros = Join-Path $DADOS "agencia-$id.err"
  $linha = "/c `"`"$(Java)`" -jar `"$JAR`" >> `"$saida`" 2>> `"$erros`"`""
  Start-Process -FilePath 'cmd.exe' -ArgumentList $linha -WorkingDirectory $DIR_AGENCIA -WindowStyle Hidden | Out-Null
  Remove-Item Env:FALHA_2PC -ErrorAction SilentlyContinue
}

function PidDaAgencia([int]$id) {
  $conexao = Get-NetTCPConnection -LocalPort (4000 + $id) -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
  if ($conexao) { return $conexao.OwningProcess }
  return $null
}

function Derrubar([int]$id) {
  $processo = PidDaAgencia $id
  if ($processo) {
    Stop-Process -Id $processo -Force
    Esperar { -not (NoAr $id) } "agencia $id sair do ar" 20
  }
}

function Lider {
  foreach ($id in 0..2) {
    try {
      $r = Invoke-RestMethod -Uri "$(Url $id)/bully/lider" -TimeoutSec 2
      if ($null -ne $r.liderAtual) { return $r.liderAtual }
    } catch {}
  }
  return $null
}

switch ($Acao) {
  'subir' {
    foreach ($id in $Agencias) { if (-not (NoAr $id)) { SubirProcesso $id } }
    foreach ($id in $Agencias) { Esperar { NoAr $id } "agencia $id responder" }
    Esperar { $null -ne (Lider) } 'eleicao de lider' 30
    Write-Host "Agencias $($Agencias -join ', ') no ar. Lider: $(Lider)"
  }
  'derrubar' { foreach ($id in $Agencias) { Derrubar $id }; Write-Host "Agencias $($Agencias -join ', ') derrubadas." }
  'parar' { foreach ($id in 0..2) { Derrubar $id }; Write-Host 'Todas as agencias paradas.' }
  'limpar' {
    foreach ($id in 0..2) { if (NoAr $id) { throw "Pare as agencias antes de limpar (agencia $id no ar)." } }
    if (Test-Path $DADOS) {
      $copia = Join-Path $DADOS ('anteriores-' + (Get-Date -Format 'yyyy-MM-ddTHH-mm-ss'))
      $itens = Get-ChildItem $DADOS -File
      if ($itens) {
        New-Item -ItemType Directory -Path $copia | Out-Null
        $itens | Move-Item -Destination $copia
        Write-Host "Estado e logs movidos para $copia"
      }
    }
  }
  'lider' { Lider }
  default {
    Write-Host @'
Uso: powershell -ExecutionPolicy Bypass -File scripts\sprint4.ps1 <acao> [agencias] [-Falha <ponto>]
  subir [0,1,2]     sobe as agencias como processos locais (TOKEN_INTERNO do .env ou 'troque-este-segredo')
  derrubar <ids>    derruba agencias (kill do processo)
  parar             derruba todas
  limpar            move estado e logs de agencia\data para uma pasta anteriores-<data>
  lider             mostra a lider atual
Falhas: -Falha <ponto> vale para as agencias deste comando; ou defina $env:FALHA_2PC_<id> antes de subir.
'@
  }
}
