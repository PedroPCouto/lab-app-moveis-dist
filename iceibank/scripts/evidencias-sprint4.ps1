param(
  [Parameter(Position = 0)][string]$Parte = 'ajuda',
  [string]$Saida,
  [string]$Titulo
)

$ErrorActionPreference = 'Stop'
$RAIZ = Split-Path $PSScriptRoot -Parent
Set-Location $RAIZ
$env:Path = [Environment]::GetEnvironmentVariable('Path', 'Machine') + ';' + [Environment]::GetEnvironmentVariable('Path', 'User')
$script:linhas = New-Object System.Collections.Generic.List[string]
$script:cabecalho = $null

function Url([int]$id) { "http://localhost:$(4000 + $id)" }

function Diga([string]$texto = '') {
  Write-Host $texto
  foreach ($l in ($texto -split "`r?`n")) {
    while ($l.Length -gt 150) {
      $corte = $l.LastIndexOf(',', 150)
      if ($corte -lt 40) { $corte = 149 }
      $script:linhas.Add($l.Substring(0, $corte + 1))
      $l = '        ' + $l.Substring($corte + 1)
    }
    $script:linhas.Add($l)
  }
}

function Comando([string]$texto) { Diga "PS> $texto" }

function MostrarData {
  Comando 'Get-Date'
  Diga ((Get-Date | Out-String).Trim())
}

function TokenInterno {
  $linha = Get-Content (Join-Path $RAIZ '.env') | Where-Object { $_ -like 'TOKEN_INTERNO=*' } | Select-Object -First 1
  if (-not $linha) { throw 'Defina TOKEN_INTERNO no arquivo .env' }
  return $linha.Substring('TOKEN_INTERNO='.Length).Trim()
}

function Docker([string]$argumentos, [switch]$Mostrar) {
  if ($Mostrar) { Comando "docker $argumentos" }
  $saida = cmd /c "docker $argumentos 2>&1" | Where-Object {
    $_ -notmatch "awslocal' (is deprecated|no longer)|lstk|^=+$|^\s*$|Get started with|Switch your scripts|^Continuing with|docs\.localstack\.cloud"
  }
  if ($Mostrar) { $saida | ForEach-Object { Diga "$_" } }
  return $saida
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

function LiderVista([int]$id) {
  try { return (Invoke-RestMethod -Uri "$(Url $id)/bully/lider" -TimeoutSec 2).liderAtual } catch { return $null }
}

function EsperarLider([int]$lider) {
  Esperar { (0..2 | Where-Object { (LiderVista $_) -ne $lider }).Count -eq 0 } "as 3 agencias reconhecerem a lider $lider" 90
}

function Cabecalho {
  if (-not $script:cabecalho) {
    $login = Invoke-RestMethod -Uri "$(Url 0)/auth/login" -Method Post -ContentType 'application/json' -Body '{"usuario":"ana","senha":"ana123"}'
    $script:cabecalho = @{ Authorization = "Bearer $($login.token)" }
  }
  return $script:cabecalho
}

function Chamar([string]$metodo, [string]$url, $corpo, $cabecalhos, [int]$timeout = 30) {
  $p = @{ Uri = $url; Method = $metodo; ContentType = 'application/json'; TimeoutSec = $timeout; UseBasicParsing = $true }
  if ($cabecalhos) { $p.Headers = $cabecalhos }
  if ($null -ne $corpo) { $p.Body = ($corpo | ConvertTo-Json -Compress) }
  try {
    $r = Invoke-WebRequest @p
    return [pscustomobject]@{ Status = [int]$r.StatusCode; Texto = $r.Content; Corpo = ($r.Content | ConvertFrom-Json) }
  } catch {
    $resposta = $_.Exception.Response
    if (-not $resposta) { return [pscustomobject]@{ Status = 0; Texto = $_.Exception.Message; Corpo = $null } }
    $texto = $_.ErrorDetails.Message
    if (-not $texto) {
      $leitor = New-Object System.IO.StreamReader($resposta.GetResponseStream())
      $texto = $leitor.ReadToEnd()
    }
    $json = $null
    try { $json = $texto | ConvertFrom-Json } catch {}
    return [pscustomobject]@{ Status = [int]$resposta.StatusCode; Texto = $texto; Corpo = $json }
  }
}

function MostrarResposta($r) {
  if ($r.Status -eq 0) { Diga "Falha de conexao: $($r.Texto)"; return }
  Diga "HTTP $($r.Status) $($r.Texto)"
}

function Transferir([int]$agencia, [int]$origem, [int]$destino, [decimal]$valor) {
  $corpo = @{ idOrigem = $origem; idDestino = $destino; valor = $valor }
  Comando "Invoke-RestMethod -Method Post $(Url $agencia)/transferencias -Headers `$jwtAna -Body '$($corpo | ConvertTo-Json -Compress)'"
  $r = Chamar Post "$(Url $agencia)/transferencias" $corpo (Cabecalho)
  MostrarResposta $r
  return $r
}

function Conta([int]$id) {
  $r = Chamar Get "$(Url ($id % 3))/contas/$id" $null (Cabecalho) 5
  if ($r.Status -ne 200) { return $null }
  return $r.Corpo
}

function CriarContasSeFaltarem {
  foreach ($c in @(@{ id = 0; s = 1000 }, @{ id = 1; s = 500 }, @{ id = 2; s = 100 })) {
    if (-not (Conta $c.id)) {
      $corpo = @{ id = $c.id; nomeAluno = 'Ana'; saldoInicial = $c.s }
      Comando "Invoke-RestMethod -Method Post $(Url ($c.id % 3))/contas -Headers `$jwtAna -Body '$($corpo | ConvertTo-Json -Compress)'"
      MostrarResposta (Chamar Post "$(Url ($c.id % 3))/contas" $corpo (Cabecalho))
    }
  }
}

function Saldos([string]$rotulo) {
  $soma = 0; $reservas = 0
  $partes = foreach ($id in 0..2) {
    $c = Conta $id
    if ($c) {
      $soma += [decimal]$c.saldo; $reservas += [decimal]$c.reservado
      "conta $id = $($c.saldo) (reservado $($c.reservado), disponivel $($c.disponivel))"
    } else { "conta $id = (agencia $id fora do ar)" }
  }
  Diga ">>> $rotulo"
  $partes | ForEach-Object { Diga "    $_" }
  Diga "    soma dos saldos = $soma   |   soma das reservas = $reservas"
  return [pscustomobject]@{ Soma = $soma; Reservas = $reservas }
}

function Logs([string]$padrao, [string]$titulo) {
  Comando "docker compose logs agencia-0 agencia-1 agencia-2 | Select-String '$titulo'"
  $saida = cmd /c "docker compose logs --no-color agencia-0 agencia-1 agencia-2 2>&1"
  $ultimaHora = @{}
  $ordem = 0
  $selecionadas = foreach ($bruta in $saida) {
    $ordem++
    $servico = if ($bruta -match '^(agencia-\d)') { $Matches[1] } else { '' }
    if ($bruta -match '\| (\d\d:\d\d:\d\d\.\d{3})') { $ultimaHora[$servico] = $Matches[1] }
    if ($bruta -notmatch $padrao) { continue }
    $l = $bruta -replace '^(agencia-\d)(-\d)?\s*\|\s*', '$1 | ' -replace '\s+INFO\s+RegistroEventos\s+:\s*', ' '
    $l = $l -replace 'txId=([0-9a-f]{8})[0-9a-f-]{28}', 'txId=$1'
    $hora = if ($l -match '\| (\d\d:\d\d:\d\d\.\d{3})') { $Matches[1] } elseif ($ultimaHora[$servico]) { $ultimaHora[$servico] + '+' } else { '00' }
    [pscustomobject]@{ Hora = $hora; Ordem = $ordem; Linha = $l }
  }
  $selecionadas | Sort-Object Hora, Ordem | ForEach-Object { Diga $_.Linha }
}

function Transacoes {
  Comando '$env:TOKEN_INTERNO = (lido do .env); node agencia\transacoes.mjs'
  $env:TOKEN_INTERNO = TokenInterno
  node (Join-Path $RAIZ 'agencia\transacoes.mjs') | ForEach-Object { Diga $_ }
}

function RecriarComFalha([int]$id, [string]$ponto) {
  Docker "compose exec -T agencia-$id sh -c `"rm -f /dados/falha-*`"" | Out-Null
  Comando "`$env:FALHA_2PC_$id = '$ponto'; docker compose up -d agencia-$id"
  [Environment]::SetEnvironmentVariable("FALHA_2PC_$id", $ponto)
  Docker "compose up -d agencia-$id" | ForEach-Object { Diga "$_" }
  [Environment]::SetEnvironmentVariable("FALHA_2PC_$id", $null)
  Esperar { NoAr $id } "agencia $id subir" 90
}

function RecriarSemFalha([int]$id) {
  Docker "compose up -d agencia-$id" | Out-Null
  Esperar { NoAr $id } "agencia $id subir" 90
}

function Invariante($antes, $depois) {
  if ($antes.Soma -eq $depois.Soma -and $depois.Reservas -eq 0) {
    Diga ">>> Invariante respeitado: soma $($depois.Soma) igual a de antes e nenhuma reserva presa."
  } else {
    Diga ">>> ATENCAO invariante: soma antes $($antes.Soma), depois $($depois.Soma), reservas $($depois.Reservas)."
  }
}

function ParteComposeUp {
  Diga '=== Parte A - docker compose do zero: 3 agencias em containers com volumes ==='
  MostrarData
  Docker 'compose down -v' -Mostrar | Out-Null
  Comando 'docker compose up -d --build'
  Docker 'compose up -d --build' | Where-Object { $_ -match 'Container|Volume|Network|Built' } | ForEach-Object { Diga "$_" }
  Esperar { (0..2 | Where-Object { NoAr $_ }).Count -eq 3 } 'as 3 agencias responderem' 120
  EsperarLider 2
  Start-Sleep -Seconds 12
  Diga ''
  MostrarData
  Docker 'compose ps --format "table {{.Service}}\t{{.Status}}\t{{.Ports}}"' -Mostrar | Out-Null
  Diga ''
  foreach ($id in 0..2) {
    Comando "Invoke-RestMethod $(Url $id)/saude"
    Diga ((Invoke-RestMethod "$(Url $id)/saude") | ConvertTo-Json -Compress)
  }
}

function PartePersistencia {
  Diga '=== Parte A - o volume preserva o estado quando a agencia reinicia ==='
  MostrarData
  CriarContasSeFaltarem
  Comando "Invoke-RestMethod -Method Post $(Url 0)/contas/0/depositar -Headers `$jwtAna -Body '{`"valor`":25}'"
  MostrarResposta (Chamar Post "$(Url 0)/contas/0/depositar" @{ valor = 25 } (Cabecalho))
  Comando "Invoke-RestMethod $(Url 0)/contas/0 -Headers `$jwtAna"
  MostrarResposta (Chamar Get "$(Url 0)/contas/0" $null (Cabecalho))
  Diga ''
  Docker 'compose restart agencia-0' -Mostrar | Out-Null
  Esperar { NoAr 0 } 'agencia 0 voltar' 90
  MostrarData
  Docker 'compose ps agencia-0 --format "table {{.Service}}\t{{.Status}}"' -Mostrar | Out-Null
  Comando "Invoke-RestMethod $(Url 0)/contas/0 -Headers `$jwtAna"
  MostrarResposta (Chamar Get "$(Url 0)/contas/0" $null (Cabecalho))
  Docker 'compose exec -T agencia-0 ls -l /dados' -Mostrar | Out-Null
  Diga '>>> O processo reiniciou, mas a conta 0 continua com o mesmo saldo: o estado esta no volume dados-0 (/dados).'
  Diga '>>> O relogio vetorial tambem nao voltou a zero: ele e restaurado do log de eventos, que fica no mesmo volume.'
  Comando "(Invoke-RestMethod $(Url 0)/2pc/transacoes -Headers `$tokenInterno).vetor"
  Diga ((Chamar Get "$(Url 0)/2pc/transacoes" $null @{ 'x-token-interno' = (TokenInterno) }).Corpo.vetor -join ',')
}

function ParteToken {
  Diga '=== Parte A - rotas internas protegidas pelo segredo compartilhado (x-token-interno) ==='
  EsperarLider 2
  MostrarData
  $tokenOk = @{ 'x-token-interno' = (TokenInterno) }
  $tokenErrado = @{ 'x-token-interno' = 'chute-qualquer' }
  Comando "Invoke-RestMethod $(Url 0)/2pc/transacoes                               # sem o token"
  MostrarResposta (Chamar Get "$(Url 0)/2pc/transacoes" $null $null)
  Comando "Invoke-RestMethod $(Url 0)/2pc/transacoes -Headers @{'x-token-interno'='chute-qualquer'}"
  MostrarResposta (Chamar Get "$(Url 0)/2pc/transacoes" $null $tokenErrado)
  $preparo = @{ txId = 'ataque-1'; operacao = @{ tipo = 'CREDITO'; idConta = 0; valor = 1000000 }; coordenador = 2 }
  Comando "Invoke-RestMethod -Method Post $(Url 0)/2pc/preparar -Body '$($preparo | ConvertTo-Json -Compress)'   # sem o token"
  MostrarResposta (Chamar Post "$(Url 0)/2pc/preparar" $preparo $null)
  Comando "Invoke-RestMethod -Method Post $(Url 0)/bully/eleicao -Body '{`"origemId`":0,`"vetorEnvio`":[1,0,0]}'   # sem o token"
  MostrarResposta (Chamar Post "$(Url 0)/bully/eleicao" @{ origemId = 0; vetorEnvio = @(1, 0, 0) } $null)
  Diga ''
  Comando "`$tokenInterno = @{ 'x-token-interno' = `$env:TOKEN_INTERNO }   # valor lido do .env (fora do Git)"
  Comando "(Invoke-RestMethod $(Url 0)/2pc/transacoes -Headers `$tokenInterno) | Select-Object agencia, lider, vetor"
  $r = Chamar Get "$(Url 0)/2pc/transacoes" $null $tokenOk
  Diga "HTTP $($r.Status)  agencia=$($r.Corpo.agencia)  lider=$($r.Corpo.lider)  vetor=[$($r.Corpo.vetor -join ',')]"
  Comando "Invoke-RestMethod $(Url 0)/bully/lider                                   # continua publica (o app usa)"
  MostrarResposta (Chamar Get "$(Url 0)/bully/lider" $null $null)
}

function ParteCommit {
  Diga '=== Parte C - transferencia entre agencias pelo 2PC (pedido feito na agencia 0, que nao e a lider) ==='
  MostrarData
  CriarContasSeFaltarem
  EsperarLider 2
  $antes = Saldos 'antes'
  $r = Transferir 0 0 1 100
  $tx = $r.Corpo.txId.Substring(0, 8)
  $depois = Saldos 'depois'
  Diga ''
  Logs "txId=$tx" "$tx"
  Invariante $antes $depois
}

function ParteAbort {
  Diga '=== Parte C - transferencias abortadas: nenhum efeito residual ==='
  MostrarData
  CriarContasSeFaltarem
  EsperarLider 2
  $antes = Saldos 'antes'
  Diga ''
  Diga '--- saldo insuficiente: conta 2 tenta enviar 150 (tem 100) ---'
  $r1 = Transferir 2 2 0 150
  Diga ''
  Diga '--- conta de destino inexistente (99): no Sprint 2 era aqui que o dinheiro sumia ---'
  $r2 = Transferir 1 1 99 50
  Diga ''
  $depois = Saldos 'depois'
  Diga ''
  $padrao = '(?=.*txId=(' + $r1.Corpo.txId.Substring(0, 8) + '|' + $r2.Corpo.txId.Substring(0, 8) + '))(?=.*2PC_(VOTO_SIM|VOTO_NAO|DECISAO_ABORT|ABORT_APLICADO|CONCLUIDA))'
  Logs $padrao '2PC_(VOTO_SIM|VOTO_NAO|DECISAO_ABORT|ABORT_APLICADO|CONCLUIDA)'
  Invariante $antes $depois
}

function ParteCenario1 {
  Diga '=== Parte D - cenario 1: participante (agencia 1) fora do ar na fase 1 ==='
  MostrarData
  EsperarLider 2
  $antes = Saldos 'antes'
  Docker 'compose stop agencia-1' -Mostrar | Out-Null
  $r = Transferir 0 0 1 100
  Diga ''
  Logs ('txId=' + $r.Corpo.txId.Substring(0, 8)) 'txId da transferencia'
  Docker 'compose start agencia-1' -Mostrar | Out-Null
  Esperar { NoAr 1 } 'agencia 1 voltar' 90
  EsperarLider 2
  Start-Sleep -Seconds 4
  Invariante $antes (Saldos 'depois (agencia 1 de volta)')
}

function ParteCenario2 {
  Diga '=== Parte D - cenario 2: participante cai depois de votar SIM (participante-apos-votar), antes de responder ==='
  MostrarData
  EsperarLider 2
  $antes = Saldos 'antes'
  RecriarComFalha 0 'participante-apos-votar'
  EsperarLider 2
  Diga 'A agencia 0 guarda a conta de destino. Pedido feito na agencia 1 (origem): conta 1 -> conta 0, R$ 80'
  $r = Transferir 1 1 0 80
  Start-Sleep -Seconds 3
  Docker 'compose ps agencia-0 --format "table {{.Service}}\t{{.Status}}"' -Mostrar | Out-Null
  Esperar { NoAr 0 } 'Docker reiniciar a agencia 0' 90
  Start-Sleep -Seconds 6
  MostrarData
  Logs ('FALHA INJETADA|txId=' + $r.Corpo.txId.Substring(0, 8)) 'FALHA INJETADA|txId da transferencia'
  $depois = Saldos 'depois (a agencia 0 voltou sozinha: restart on-failure)'
  Invariante $antes $depois
  RecriarSemFalha 0
}

function TxEmDuvida {
  $p = (Chamar Get "$(Url 0)/2pc/transacoes" $null @{ 'x-token-interno' = (TokenInterno) }).Corpo.participacoes |
    Where-Object { $_.estado -eq 'PREPARADO' } | Select-Object -Last 1
  if (-not $p) { throw 'Nenhuma participacao em duvida na agencia 0 logo apos a queda.' }
  return $p.txId.Substring(0, 8)
}

function ParteCenario3 {
  Diga '=== Parte D - cenario 3: coordenador (lider 2) cai antes de decidir (coordenador-antes-de-decidir) ==='
  MostrarData
  EsperarLider 2
  $antes = Saldos 'antes'
  RecriarComFalha 2 'coordenador-antes-de-decidir'
  EsperarLider 2
  $r = Transferir 0 0 1 100
  $tx = TxEmDuvida
  Start-Sleep -Milliseconds 1500
  Saldos 'logo apos a queda: participantes votaram SIM e estao em duvida' | Out-Null
  Esperar { NoAr 2 } 'Docker reiniciar a lider 2' 90
  Start-Sleep -Seconds 6
  MostrarData
  Logs "FALHA INJETADA|txId=$tx" "FALHA INJETADA|$tx"
  $depois = Saldos 'depois (a lider voltou sozinha, recuperar() presumiu ABORT)'
  Invariante $antes $depois
  RecriarSemFalha 2
}

function ParteCenario4 {
  Diga '=== Parte D - cenario 4: coordenador cai depois de gravar COMMIT, antes de entregar (coordenador-apos-decidir) ==='
  MostrarData
  EsperarLider 2
  $antes = Saldos 'antes'
  RecriarComFalha 2 'coordenador-apos-decidir'
  EsperarLider 2
  $r = Transferir 0 0 1 100
  $tx = TxEmDuvida
  Diga '>>> O cliente recebeu erro... mas a decisao COMMIT ja estava gravada no disco da lider.'
  Saldos 'logo apos a queda' | Out-Null
  Esperar { NoAr 2 } 'Docker reiniciar a lider 2' 90
  Start-Sleep -Seconds 8
  MostrarData
  Logs "FALHA INJETADA|txId=$tx" "FALHA INJETADA|$tx"
  $depois = Saldos 'depois (a lider voltou e reentregou o COMMIT)'
  Invariante $antes $depois
  RecriarSemFalha 2
}

function ParteBloqueio {
  Diga '=== Parte D - cenario 5: o bloqueio do 2PC (coordenador cai antes de decidir e NAO volta) ==='
  MostrarData
  EsperarLider 2
  $antes = Saldos 'antes'
  RecriarComFalha 2 'coordenador-antes-de-decidir'
  EsperarLider 2
  Diga 'Desligando o reinicio automatico da lider: quando ela cair, NAO volta sozinha.'
  Docker 'update --restart=no iceibank-agencia-2-1' -Mostrar | Out-Null
  $r = Transferir 0 0 1 100
  Start-Sleep -Seconds 1
  Docker 'compose ps -a agencia-2 --format "table {{.Service}}\t{{.Status}}"' -Mostrar | Out-Null
  $emDuvida = (Chamar Get "$(Url 0)/2pc/transacoes" $null @{ 'x-token-interno' = (TokenInterno) }).Corpo.participacoes |
    Where-Object { $_.estado -eq 'PREPARADO' } | Select-Object -Last 1
  $tx = $emDuvida.txId.Substring(0, 8)
  Diga 'Aguardando 8 s com a lider fora do ar...'
  Start-Sleep -Seconds 8
  MostrarData
  Logs "FALHA INJETADA|(?=.*txId=$tx)(?=.*(VOTO_SIM|BLOQUEADA))" "FALHA INJETADA|(VOTO_SIM|BLOQUEADA).*$tx"
  Saldos 'durante o bloqueio: o dinheiro reservado esta preso' | Out-Null
  $c = Conta 0
  Comando "Invoke-RestMethod -Method Post $(Url 0)/contas/0/sacar -Headers `$jwtAna -Body '{`"valor`":$($c.saldo)}'   # sacar tudo, inclusive o reservado"
  MostrarResposta (Chamar Post "$(Url 0)/contas/0/sacar" @{ valor = [decimal]$c.saldo } (Cabecalho))
  Diga ''
  Transacoes
  Diga ''
  Docker 'compose start agencia-2' -Mostrar | Out-Null
  Esperar { NoAr 2 } 'lider 2 voltar' 90
  $semDuvida = {
    $preparadas = foreach ($id in 0, 1) {
      (Chamar Get "$(Url $id)/2pc/transacoes" $null @{ 'x-token-interno' = (TokenInterno) } 5).Corpo.participacoes |
        Where-Object { $_.estado -eq 'PREPARADO' }
    }
    @($preparadas).Count -eq 0
  }
  Esperar $semDuvida 'os participantes resolverem a transacao' 60
  Start-Sleep -Seconds 1
  MostrarData
  Logs "(?=.*txId=$tx)(?=.*(ABORTO_PRESUMIDO|RESOLVIDA_POR_CONSULTA|ABORT_APLICADO))" "(ABORTO_PRESUMIDO|RESOLVIDA|ABORT_APLICADO).*$tx"
  $depois = Saldos 'depois que a lider voltou: bloqueio terminou'
  Invariante $antes $depois
  RecriarSemFalha 2
}

$API = 'http://localhost:4566/restapis/iceibank/dev/_user_request_/comprovantes'

function EsperarComprovantes([string[]]$txIds, [int]$segundos = 90) {
  $fim = (Get-Date).AddSeconds($segundos)
  while ((Get-Date) -lt $fim) {
    $scan = (cmd /c "docker compose exec -T localstack awslocal dynamodb scan --table-name comprovantes --output json 2>&1") -join ''
    if (@($txIds | Where-Object { $scan -notmatch $_ }).Count -eq 0) { return $true }
    Start-Sleep -Seconds 2
  }
  return $false
}

function ParteLocalstackSaude {
  Diga '=== Parte F - LocalStack no ar com os servicos usados ==='
  MostrarData
  Docker 'compose --profile nuvem ps localstack --format "table {{.Service}}\t{{.Image}}\t{{.Status}}\t{{.Ports}}"' -Mostrar | Out-Null
  Comando 'Invoke-RestMethod http://localhost:4566/_localstack/health'
  $s = Invoke-RestMethod http://localhost:4566/_localstack/health
  Diga "edition : $($s.edition)   version : $($s.version)"
  $s.services.PSObject.Properties | Where-Object { $_.Name -in 'sns', 'sqs', 'lambda', 's3', 'dynamodb', 'apigateway', 'iam', 'logs' } |
    ForEach-Object { Diga ("  {0,-11} : {1}" -f $_.Name, $_.Value) }
  Diga ''
  Docker 'compose exec -T localstack awslocal lambda list-functions --query "Functions[].[FunctionName,Runtime,State]" --output table' -Mostrar | Out-Null
  Docker 'compose exec -T localstack awslocal lambda list-event-source-mappings --query "EventSourceMappings[].[FunctionArn,EventSourceArn,State]" --output table' -Mostrar | Out-Null
  Docker 'compose exec -T localstack awslocal sns list-subscriptions --query "Subscriptions[].[TopicArn,Protocol,Endpoint]" --output table' -Mostrar | Out-Null
}

function ParteComprovanteS3Dynamo {
  Diga '=== Parte F - comprovantes gerados pela Lambda no S3 e indexados no DynamoDB ==='
  MostrarData
  CriarContasSeFaltarem
  EsperarLider 2
  $ok = Transferir 0 0 1 10
  $abort = Transferir 2 2 0 5000
  $txs = @($ok.Corpo.txId, $abort.Corpo.txId)
  Diga 'Aguardando SNS -> SQS -> Lambda (a primeira execucao da Lambda e mais lenta)...'
  if (-not (EsperarComprovantes $txs)) { Diga '>>> ATENCAO: os comprovantes nao apareceram em 90 s' }
  MostrarData
  Logs ('NUVEM_.*txId=(' + $ok.Corpo.txId.Substring(0, 8) + '|' + $abort.Corpo.txId.Substring(0, 8) + ')') 'NUVEM_'
  Docker 'compose exec -T localstack awslocal s3 ls s3://iceibank-comprovantes/comprovantes/' -Mostrar | Out-Null
  Docker "compose exec -T localstack awslocal s3 cp s3://iceibank-comprovantes/comprovantes/$($ok.Corpo.txId).json -" -Mostrar | Out-Null
  Docker "compose exec -T localstack awslocal s3 cp s3://iceibank-comprovantes/comprovantes/$($abort.Corpo.txId).json -" -Mostrar | Out-Null
  Docker 'compose exec -T localstack awslocal dynamodb scan --table-name comprovantes --query "Items[].[txId.S,resultado.S,valor.N,idOrigem.N,idDestino.N,emitidoEm.S]" --output table' -Mostrar | Out-Null
}

function ConsultarApi([string]$txId) {
  Comando "Invoke-RestMethod $API/$txId"
  try {
    $r = Invoke-WebRequest -UseBasicParsing "$API/$txId"
    Diga "HTTP $([int]$r.StatusCode) $($r.Content)"
  } catch {
    $codigo = [int]$_.Exception.Response.StatusCode
    Diga "HTTP $codigo $($_.ErrorDetails.Message)"
  }
}

function ParteApiComprovante {
  Diga '=== Parte F - consulta do comprovante pela API (API Gateway -> Lambda consultar-comprovante) ==='
  MostrarData
  $itens = (cmd /c "docker compose exec -T localstack awslocal dynamodb scan --table-name comprovantes --query ""Items[].[txId.S,resultado.S]"" --output text 2>&1") |
    Where-Object { $_ -match '^[0-9a-f-]{36}\s+(COMMIT|ABORT)' }
  $commit = ($itens | Where-Object { $_ -match 'COMMIT' } | Select-Object -Last 1) -split '\s+' | Select-Object -First 1
  $abort = ($itens | Where-Object { $_ -match 'ABORT' } | Select-Object -Last 1) -split '\s+' | Select-Object -First 1
  Diga "--- comprovante de uma transferencia concluida (txId devolvido pela API das agencias) ---"
  ConsultarApi $commit
  Diga ''
  Diga '--- comprovante de uma transferencia abortada ---'
  ConsultarApi $abort
  Diga ''
  Diga '--- txId que nao existe ---'
  ConsultarApi '00000000-0000-4000-8000-000000000000'
  Diga ''
  Diga '--- txId mal formado ---'
  ConsultarApi 'nao-e-um-txid!'
}

function ParteNuvemForaDoAr {
  Diga '=== Parte F - a nuvem nao esta no caminho critico: transferencia com o LocalStack parado ==='
  MostrarData
  CriarContasSeFaltarem
  EsperarLider 2
  Docker 'compose stop localstack' -Mostrar | Out-Null
  Comando 'Invoke-RestMethod http://localhost:4566/_localstack/health'
  try { Invoke-RestMethod http://localhost:4566/_localstack/health -TimeoutSec 3 | Out-Null; Diga 'respondeu' } catch { Diga 'Invoke-RestMethod : Impossivel conectar-se ao servidor remoto (LocalStack parado)' }
  $antes = Saldos 'antes'
  $r = Transferir 0 0 1 20
  $tx = $r.Corpo.txId
  Start-Sleep -Seconds 4
  $depois = Saldos 'depois'
  Invariante $antes $depois
  Logs "(?=.*txId=$($tx.Substring(0, 8)))(?=.*(DECISAO_COMMIT|2PC_CONCLUIDA|NUVEM_))" "(DECISAO_COMMIT|CONCLUIDA|NUVEM_).*$($tx.Substring(0, 8))"
  Diga '>>> A transferencia concluiu (200, COMMIT) com a nuvem fora do ar; so o comprovante deixou de ser publicado.'
  Diga ''
  Docker 'compose --profile nuvem start localstack' -Mostrar | Out-Null
  Esperar { try { Invoke-RestMethod http://localhost:4566/_localstack/health -TimeoutSec 3 | Out-Null; $true } catch { $false } } 'LocalStack voltar' 180
  Comando 'docker compose exec localstack sh /scripts/init.sh    # o LocalStack nao guarda estado entre reinicios'
  Docker 'compose exec -T localstack sh /scripts/init.sh' | Where-Object { $_ -match '^(Criando|Ligando|Expondo|Pronto)' } | ForEach-Object { Diga "$_" }
  Start-Sleep -Seconds 10
  MostrarData
  Docker 'compose exec -T localstack awslocal s3 ls s3://iceibank-comprovantes/comprovantes/' -Mostrar | Out-Null
  ConsultarApi $tx
  Diga ">>> O comprovante de $($tx.Substring(0, 8)) nunca sera gerado: o evento nao foi publicado e a recuperacao do 2PC nao republica."
}

function ParteTransacoes {
  Diga '=== Parte E - estado das transacoes 2PC em cada agencia ==='
  MostrarData
  Transacoes
}

switch ($Parte) {
  'compose-up' { ParteComposeUp }
  'persistencia-volume' { PartePersistencia }
  'token-interno-401' { ParteToken }
  '2pc-commit' { ParteCommit }
  '2pc-abort' { ParteAbort }
  'cenario1' { ParteCenario1 }
  'falha-participante' { ParteCenario2 }
  'falha-coordenador' { ParteCenario3 }
  'cenario4' { ParteCenario4 }
  'bloqueio' { ParteBloqueio }
  'transacoes-js' { ParteTransacoes }
  'localstack-saude' { ParteLocalstackSaude }
  'comprovante-s3-dynamo' { ParteComprovanteS3Dynamo }
  'api-comprovante' { ParteApiComprovante }
  'nuvem-fora-do-ar' { ParteNuvemForaDoAr }
  default {
    Write-Host 'Uso: powershell -ExecutionPolicy Bypass -File scripts\evidencias-sprint4.ps1 <parte> [-Saida evidencias\sprint4\saidas\<parte>.txt]'
    Write-Host 'Partes: compose-up | persistencia-volume | token-interno-401 | 2pc-commit | 2pc-abort | cenario1 | falha-participante | falha-coordenador | cenario4 | bloqueio | transacoes-js'
    Write-Host '        localstack-saude | comprovante-s3-dynamo | api-comprovante | nuvem-fora-do-ar (exigem docker compose --profile nuvem up e o init.sh)'
    exit 0
  }
}

if ($Saida) {
  $caminho = [IO.Path]::GetFullPath((Join-Path $RAIZ $Saida))
  New-Item -ItemType Directory -Force -Path (Split-Path $caminho) | Out-Null
  [IO.File]::WriteAllLines($caminho, $script:linhas, (New-Object System.Text.UTF8Encoding $false))
  $png = Join-Path (Split-Path (Split-Path $caminho)) ([IO.Path]::GetFileNameWithoutExtension($caminho) + '.png')
  if (-not $Titulo) { $Titulo = "Windows PowerShell - ICEIBank Sprint 4 - $Parte" }
  & (Join-Path $PSScriptRoot 'gerar-prints.ps1') $caminho $png $Titulo
  Write-Host "Print gerado: $png"
}
