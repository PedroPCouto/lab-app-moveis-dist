# ICEIBank - Sprint 4: Parte C - O coordenador, a recuperação e a nova transferir

**Conceito:**
- A decisão só vale depois de gravada em disco: é o ponto sem volta.
- COMMIT só com todos SIM. Timeout conta como NAO.
- A decisão é entregue a todos; participante fora do ar recebe reentrega periódica até confirmar.
- **Aborto presumido:** coordenador que volta sem decisão registrada decide ABORT. É seguro: ninguém recebeu COMMIT.
- Participante em dúvida que pergunta por transação desconhecida recebe ABORT.

## 7.1 Coordenador

Constantes: `TIMEOUT_MS = 2000`, `INTERVALO_REENTREGA_MS = 3000`.

Coordenação: `{txId (UUID), estado: PREPARANDO|DECIDIDA|CONCLUIDA, decisao: null|COMMIT|ABORT, participantes:[{agencia, operacao, voto, motivo, confirmou}]}`, com débito (agência `idOrigem % 3`) e crédito (agência `idDestino % 3`).

**`coordenar({idOrigem, idDestino, valor})`**
1. Cria a coordenação PREPARANDO, **salva**, loga `2PC_INICIO`.
2. Fase 1 em paralelo, `pedirVoto` para cada participante: loga `2PC_PREPARAR_ENVIADO`, `POST /2pc/preparar {txId, operacao, coordenador: idAgencia, vetorEnvio}` com timeout de 2 s, `aoReceber` do vetor da resposta, guarda `voto` e `motivo`. Erro ou timeout: voto NAO, motivo `Agência não respondeu a tempo.`, loga `2PC_VOTO_TIMEOUT`.
3. **`falhar('coordenador-antes-de-decidir')`**.
4. Decisão: COMMIT se todos SIM, senão ABORT; estado DECIDIDA; **salva**; loga `2PC_DECISAO_<decisao>`.
5. **`falhar('coordenador-apos-decidir')`**.
6. `eventosNuvem.publicarDecisao(coord)` (Parte F, fora do caminho crítico; opcional até lá).
7. Fase 2 em paralelo, `entregarDecisao` (pula quem já confirmou): loga `2PC_DECISAO_ENVIADA`, `POST /2pc/decidir {txId, decisao, vetorEnvio}`; sucesso marca `confirmou = true`; erro fica para a reentrega.
8. `concluirSeTudoConfirmado`: DECIDIDA e todos confirmaram passa a CONCLUIDA, salva e loga `2PC_CONCLUIDA`.
9. Devolve `{txId, resultado: decisao, motivos: [motivos dos não-SIM], pendentesDeConfirmacao: [agências sem confirmação]}`.

**`reentregarPendentes()`** (a cada 3 s, com trava): para cada coordenação DECIDIDA, reentrega a quem não confirmou e tenta concluir.

**`recuperar()`** (uma vez, antes de aceitar requisições): toda coordenação PREPARANDO vira `decisao=ABORT, estado=DECIDIDA`, logando `2PC_ABORTO_PRESUMIDO`. Salva se mudou algo. A reentrega depois entrega o ABORT.

**`statusDe(txId)`**: desconhecida devolve `{decisao:'ABORT', observacao:'transação desconhecida (aborto presumido)'}`; com decisão devolve `{decisao}`; senão `{decisao:'EM_ANDAMENTO'}`.

## 7.2 Transferências (atualizado)

`POST /transferencias {idOrigem, idDestino, valor}` (pública, com JWT se já tinha):
- Validação: ids inteiros e `valor > 0`, senão 400. Origem igual ao destino: 400.
- Sem líder: 503 `Sem líder eleito no momento. Tente novamente.`
- Esta agência é a líder: `coordenar`, responde 200 se COMMIT, 422 se ABORT.
- Não é a líder: `POST <lider>/2pc/coordenar` com token, timeout de 15 s, repassando status e corpo.
- Exceção na chamada: 503 `Coordenador indisponível. Nada foi aplicado; tente novamente.`

`POST /2pc/coordenar` (interna): se não for a líder, 409 `Esta agência não é a líder.`; senão coordena (200/422).

Para o cliente: 200 COMMIT, 422 ABORT com motivos, 503 sem líder ou coordenador inacessível.

## 7.3 Tarefa

1. Implementar coordenador e transferências; conferir a inicialização (5.8).
2. `docker compose up --build`; transferir por uma agência que não é a líder:
   ```powershell
   Invoke-RestMethod -Uri "http://localhost:4000/transferencias" -Method Post -ContentType "application/json" -Body '{"idOrigem":0,"idDestino":1,"valor":100}'
   ```
3. Conferir débito e crédito aplicados.
4. Saldo insuficiente: ABORT com motivos e saldos inalterados.
5. Destino inexistente (`idDestino = 99`): débito não aplicado (era o caso em que o dinheiro sumia no Sprint 2).
6. Prints `2pc-commit.png` e `2pc-abort.png`, com `docker compose logs -f` visível.
7. Commit: `feat(2pc): coordenador com decisao duravel, reentrega e aborto presumido`.

## 7.4 Perguntas

1. Por que gravar a decisão antes de comunicá-la? O que aconteceria na ordem inversa com uma queda no meio?
2. Por que o aborto presumido é seguro para transações na fase 1, e presumir COMMIT não seria?
3. A mesma agência pode ser coordenadora e participante da mesma transação. Isso causa problema? Como o código lida com isso?
4. Compare com o Sprint 2 (debita e publica no RabbitMQ). Que garantia o 2PC dá? Que custo introduz (latência, disponibilidade)?
