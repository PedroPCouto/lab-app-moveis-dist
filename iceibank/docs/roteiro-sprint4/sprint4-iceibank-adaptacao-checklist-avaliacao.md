# ICEIBank - Sprint 4: Adaptação para Java, checklist e avaliação

## 11. Adaptação para Java ou Python

- **Escrita atômica:** JSON, temporário, fsync, rename. Java: `FileChannel.force(true)` e `Files.move(tmp, destino, StandardCopyOption.ATOMIC_MOVE)`. Python: `os.fsync` e `os.replace`.
- **Concorrência:** no Node não há race porque o participante é síncrono por requisição. Em Java, `preparar`, `decidir` e `salvar()` precisam de `synchronized`/`ReentrantLock`. É o erro mais provável na adaptação.
- **Timeouts:** `HttpClient` com `.timeout(Duration.ofSeconds(2))`. Todo timeout na votação conta como NAO.
- **Tarefas periódicas** (reentrega, resolução de dúvida): `ScheduledExecutorService`.
- **Contrato:** manter rotas e JSON iguais (`/2pc/preparar`, `/2pc/decidir`, `/2pc/status/:txId`, cabeçalho `x-token-interno`).
- **Lambda:** Node, Python ou Java. Contrato: ler `event.Records`, gravar no S3 e DynamoDB, devolver `batchItemFailures`, ser idempotente.
- **SNS:** AWS SDK v2 em Java, endpoint por `AWS_ENDPOINT_URL`, fora do caminho crítico, timeout curto, sem lançar exceção para o coordenador.
- **Docker:** `eclipse-temurin` + `java -jar`; o compose quase não muda.
- **Falhas:** `System.exit(1)` no mesmo ponto do protocolo, com o mesmo marcador.

## 12. Checklist de entrega

- [ ] Estado persistido em disco com escrita atômica (Parte A)
- [ ] 3 agências em containers, com volumes e reinício automático (`docker compose up` do zero)
- [ ] Rotas internas protegidas por token, com `GET /bully/lider` público
- [ ] Participante: reserva de fundos, voto durável, idempotência (Parte B)
- [ ] Coordenador: decisão durável, reentrega, aborto presumido (Parte C)
- [ ] Transferência entre agências usa o 2PC e não debita sem creditar
- [ ] 5 cenários de falha executados e documentados, invariante verificado (Parte D)
- [ ] Bloqueio do 2PC provocado e observado de propósito
- [ ] Script de transações funcionando (Parte E)
- [ ] LocalStack no ar, `gerar-comprovante` gravando no S3 e DynamoDB a cada transferência (Parte F)
- [ ] Segunda Lambda (consulta de comprovante) exposta por API (Parte F)
- [ ] Transferência concluindo com o LocalStack parado
- [ ] Segredos fora do repositório (`.env` no `.gitignore`)
- [ ] JWT, frontend web, mensageria (Sprint 2), Bully e app Flutter (Sprint 3) sem regressão
- [ ] Funcionalidade adicional implementada e documentada (2.1)
- [ ] `evidencias/sprint4/` com os prints da seção 4.2
- [ ] `RESPOSTAS.md` com as perguntas das Partes A-F, os registros dos cenários da Parte D e a funcionalidade adicional
- [ ] Declaração de uso de IA, se houver

## 13. Critérios de avaliação (20 pontos)

| Critério | Pontos | O que é observado |
|---|---|---|
| Persistência e containerização | 3 | Escrita atômica; compose do zero; volumes preservando estado |
| 2PC: participante e coordenador | 4 | Duas fases; reserva; decisão e voto duráveis; idempotência; commit só com todos SIM |
| Recuperação e testes de falha | 3 | Cenários da Parte D documentados; invariante; bloqueio explicado |
| Nuvem local com LocalStack | 4 | SNS, SQS, Lambda, S3, DynamoDB; segunda função; idempotência; nuvem fora do caminho crítico; segredos tratados |
| Segurança das rotas internas e integração com o Bully | 1 | Token interno; líder coordenando de fato |
| Observabilidade | 1 | Script de transações e logs acompanhando o protocolo |
| Continuidade | 1 | Sem regressão em JWT, frontend, mensageria e app |
| Funcionalidade adicional | 1 | Nova, funcionando e documentada |
| Commits | 1 | Histórico incremental |
| Respostas às questões | 1 | Compreensão, com referência ao observado nos testes |

A ponderação exata é definida pelo professor da turma.
