# Sprint 4 — estado atual, decisões e como continuar

> Documento de passagem de bastão (sucessor do `SPRINT3-ESTADO.md`). Atualize a cada etapa.
> **Última atualização: 06/12/2026 ~13:30 — Sprint 4 completo: Partes A–F em Docker + LocalStack, 15 prints e RESPOSTAS.**
> Prazo da entrega: **domingo 06/12/2026, 23:59**.

Roteiro (copiado do Canvas, módulo "Sprint 4"): [`docs/roteiro-sprint4/`](roteiro-sprint4/).
Checklist e critérios em `sprint4-iceibank-adaptacao-checklist-avaliacao.md`.

## Situação por item do checklist (seção 12)

| Item | Situação | Onde |
|---|---|---|
| Estado em disco com escrita atômica (A) | feito e testado | `service/EstadoDuravel.java` (tmp + `FileChannel.force` + `ATOMIC_MOVE`) |
| 3 agências em containers, volumes, restart | feito em Docker (healthy, restart on-failure, volumes) | `agencia/Dockerfile`, `docker-compose.yml`; `compose-up.png`, `persistencia-volume.png` |
| Rotas internas com token; `/bully/lider` público | feito e testado (401 sem token) | `security/TokenInternoFilter.java` |
| Participante: reserva, voto durável, idempotência (B) | feito e testado | `service/Participante.java` |
| Coordenador: decisão durável, reentrega, aborto presumido (C) | feito e testado | `service/Coordenador.java` |
| Transferência entre agências via 2PC | feito; testado com 3 processos reais | `service/TransferenciaService.java` |
| 5 cenários de falha (D) | feito em Docker, com prints: `cenario1`, `falha-participante`, `falha-coordenador`, `cenario4`, `bloqueio` | `scripts/evidencias-sprint4.ps1` |
| Bloqueio do 2PC | observado em execução real (cenário 3 com a líder fora) | logs `2PC_BLOQUEADA_AGUARDANDO_COORDENADOR` |
| Script de transações (E) | feito | `agencia/transacoes.mjs` (Node) |
| LocalStack + `gerar-comprovante` (F) | feito (SNS → SQS → Lambda → S3 + DynamoDB) | `comprovante-s3-dynamo.png`, `localstack-saude.png` |
| Segunda Lambda + API Gateway (F) | feito (200/404/400) | `serverless/consultar-comprovante`, `api-comprovante.png` |
| Transferência com LocalStack parado | feito | `nuvem-fora-do-ar.png` |
| Segredos fora do Git | feito | `.env` no `.gitignore`; modelo `.env.example` |
| Sem regressão | feito: 83 testes Java, 10 Dart, 8 Playwright do Sprint 3 | `evidencias/sprint4/regressao-sprint3/` |
| Funcionalidade adicional | feito: `GET /saude` + healthcheck no compose; extras: timeouts do 2PC configuráveis (`TPC_*`) e DLQ na fila SQS | `controller/SaudeController.java` |
| Prints em `evidencias/sprint4/` | feitos: os 13 do roteiro + cenario1, cenario4 e reteste-nuvem-* | `scripts/evidencias-sprint4.ps1 <parte> -Saida evidencias/sprint4/saidas/<parte>.txt` |
| RESPOSTAS.md (5.10, 6.6, 7.4, 8.7, 9.3, 10.7 + cenários D + adicional) | feito (A–F, cenários, adicional, continuidade) | `RESPOSTAS.md`, seção Sprint 4 |
| Vídeo de apresentação (extra, não exigido pelo roteiro) | feito (~5 min, Partes A–F, legendado) | `evidencias/sprint4/videos/sprint4-apresentacao.webm`; `e2e/sprint4.spec.js` + `e2e/apoio/painel-sprint4.html` |

## Pendências que dependem do usuário

1. ~~Instalar o Docker Desktop~~ — feito em 06/12 (Docker 29.10.1; a VM tem ~2 GB, por isso `JAVA_TOOL_OPTIONS=-Xmx256m` no compose).
2. ~~Conta no LocalStack + auth token~~ — feito (token no `.env`, fora do Git).
   `TOKEN_INTERNO=` e `SNS_TOPIC_ARN=` (modelo em `.env.example`).
3. Commits (nada commitado ainda neste sprint) e push.

## Como rodar

Sem Docker (processos locais, já testado):

```powershell
$env:JAVA_HOME = "$env:LOCALAPPDATA\AndroidDev\jdk-25.0.5+8"
cd agencia; .\mvnw.cmd package; cd ..
powershell -ExecutionPolicy Bypass -File scripts\sprint4.ps1 limpar
powershell -ExecutionPolicy Bypass -File scripts\sprint4.ps1 subir
powershell -ExecutionPolicy Bypass -File scripts\sprint4.ps1 derrubar 2
powershell -ExecutionPolicy Bypass -File scripts\sprint4.ps1 subir 2 -Falha coordenador-antes-de-decidir
node agencia\transacoes.mjs
powershell -ExecutionPolicy Bypass -File scripts\sprint4.ps1 parar
```

Com Docker (roteiro): `docker compose up --build -d`; nuvem:
`serverless\empacotar.ps1`, `docker compose --profile nuvem up --build -d`,
`docker compose exec localstack sh /scripts/init.sh`. Consulta de comprovante:
`http://localhost:4566/restapis/iceibank/dev/_user_request_/comprovantes/<txId>`.

Login para testar: `ana/ana123`, `bruno/bruno123`, `carla/carla123` (JWT em todas as rotas de conta).
As contas têm id escolhido pelo cliente (`{"id":0,"nomeAluno":"Ana","saldoInicial":1000}`), agência = id % 3.

## Decisões de projeto (e por quê)

1. **Contrato da API mantido** (JWT, `dono`, id escolhido, BigDecimal): o app e o frontend não
   mudam. O pedido de transferência continua indo para a agência da conta de origem (dona do
   JWT); ela checa a posse e **encaminha à líder** (`POST /2pc/coordenar`), ou coordena se for a líder.
2. **Uma trava global por agência** (`EstadoDuravel.comTrava`, `ReentrantLock`) protege contas,
   reservas, participações e o `salvar()`: o arquivo nunca grava um estado intermediário de outra
   operação. Nenhuma chamada de rede acontece com a trava presa (seção 11 do roteiro alertava
   para a concorrência em Java).
3. **Queda injetada com `Runtime.halt(1)`**, não `System.exit`: simula queda real (sem shutdown
   hooks nem desligamento gracioso do Spring). Marcador `falha-<id>-<ponto>.consumida` com fsync.
4. **`recuperar()` em `@PostConstruct`**: roda antes de o Tomcat aceitar conexões.
5. **Votos e entregas em paralelo** com threads virtuais; timeout de voto = NAO.
6. **Saldo insuficiente agora é 422** (antes 400), como no roteiro (8.5); a mensagem explica
   quanto está reservado. Suíte do Sprint 3 ajustada (`Erro 422`).
7. **422 da transferência abortada** traz `{erro, txId, resultado, coordenador, motivos}`;
   200 traz os campos antigos + `txId`, `resultado`, `coordenador`, `pendentesDeConfirmacao`.
8. **RabbitMQ saiu do caminho da transferência.** O consumidor de créditos e o reprocessamento
   de mensagens mortas continuam (persistindo no estado durável). `RABBITMQ_URL` deixou de ser
   obrigatória (aviso em vez de sair). A suíte e2e do **Sprint 2** testa o comportamento antigo
   (crédito assíncrono, transferência para agência fora do ar "dando certo"), que o Sprint 4
   elimina de propósito: ela fica como registro histórico.
9. **Relógio vetorial**: continua restaurado do log de eventos (desde o Sprint 3). Em container
   o log fica no volume `/dados`, então o vetor **não** volta a zero (diferente do roteiro; citar
   na pergunta A3).
10. **URLs das agências**: `AGENCIAS_HOSTS` (lista) ou `AGENCIAS_HOST`, e `AGENCIA_URL_<id>`.
11. **SNS com AWS SDK v2** (`UrlConnectionHttpClient`, 1 tentativa, timeout 2 s, thread virtual):
    nunca bloqueia nem lança para o coordenador.
12. **Lambdas em Node** (runtime `nodejs22.x`; o SDK v3 vem no runtime). API Gateway com id fixo
    via tag `_custom_id_` do LocalStack.
13. Build do app web: o Windows bloqueia `font-subset.exe` (Application Control); usar
    `flutter build web --release --no-web-resources-cdn --no-tree-shake-icons`.
14. `e2e/apoio/evidencia.js` aceita `PASTA_EVIDENCIAS` (a regressão do Sprint 3 gravou em
    `evidencias/sprint4/regressao-sprint3/` sem tocar em `evidencias/sprint3/`).

## Observações das execuções reais (06/12/2026, processos locais)

- 00:50:32 commit 0→1 R$ 100 coordenado pela 2: `2PC_INICIO` → 2 votos SIM → `2PC_DECISAO_COMMIT`
  → `2PC_CONCLUIDA` em ~66 ms. Aborts: saldo insuficiente (2→0 R$ 150) e destino 99 inexistente.
- 00:51:47 cenário 3 com queda real: a 2 caiu (`[FALHA INJETADA] coordenador-antes-de-decidir`);
  conta 0 ficou com `reservado 100`, saque de 850 recusado (422); participantes registraram
  `2PC_BLOQUEADA_AGUARDANDO_COORDENADOR` às 00:51:48; a 2 voltou às 00:51:58 com
  `2PC_ABORTO_PRESUMIDO`; 0 e 1 resolveram por consulta às 00:52:00. Soma 1600 mantida.
- Primeira tentativa do cenário 3: a transferência saiu antes de a 2 retomar a liderança e foi
  coordenada pela 1 (o ponto de falha não disparou) — esperar a líder certa antes de testar.
