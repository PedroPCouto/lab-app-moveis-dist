# ICEIBank - Sprint 4: Parte B - O participante do 2PC

**Fase 1 (votação):** o coordenador pergunta a cada participante se consegue aplicar a operação. SIM é compromisso: não pode mais mudar de ideia sozinho.
**Fase 2 (decisão):** todos SIM, COMMIT. Qualquer NAO ou sem resposta, ABORT. A decisão é comunicada a todos.

Participantes de uma transferência: agência da origem (`DEBITO`) e agência do destino (`CREDITO`). Se as duas contas estão na mesma agência, ela participa duas vezes da mesma transação.

## Regras do participante

- Voto SIM num débito: reserva o valor e **grava em disco antes de responder**.
- Voto NAO: registra o aborto, não reserva nada.
- Decisão: COMMIT move o dinheiro; ABORT libera a reserva.
- Tudo idempotente: pergunta ou decisão repetida não duplica efeito.
- Votou SIM e a decisão não chega: está **em dúvida**. Não decide sozinho; pergunta ao coordenador repetidamente.

## 6.1 Injeção de falhas (`falhas`)

`falhar(ponto)`: se `FALHA_2PC == ponto` e o marcador `DATA_DIR/falha-<idAgencia>-<ponto>.consumida` não existe, cria o marcador, loga `[FALHA INJETADA] <ponto>: derrubando a agência <id> agora` e sai com código 1. O marcador evita loop de quedas com o restart do Docker. Em Java: `System.exit(1)`.

## 6.2 Participante

Constantes: `TIMEOUT_MS = 2000`, `INTERVALO_RESOLUCAO_MS = 3000`.

Participação: `{txId, coordenador, operacao:{tipo, idConta, valor}, estado: PREPARADO|COMMITADO|ABORTADO, motivo?}`, guardada em `estado.participacoes` com chave **`txId:tipo`** (o tipo entra porque a mesma agência pode ser débito e crédito da mesma transação).

**`preparar({txId, operacao, coordenador, vetorEnvio})`**
1. Se `vetorEnvio`, `relogio.aoReceber`.
2. Já existe a chave: responde de novo o mesmo voto (`NAO` se ABORTADO, senão `SIM`). Idempotência.
3. Conta inexistente: motivo `Conta não encontrada nesta agência.` Débito com `saldoDisponivel < valor`: motivo `Saldo insuficiente.`
4. Com motivo: grava a participação ABORTADA, salva, loga `2PC_VOTO_NAO` e devolve `{voto:'NAO', motivo, vetorEnvio}`.
5. Senão: se DEBITO, `reservado += valor`; grava PREPARADO; **`salvar()`**; loga `2PC_VOTO_SIM`; **`falhar('participante-apos-votar')`**; devolve `{voto:'SIM', vetorEnvio}`.

**`decidir({txId, decisao, vetorEnvio})`**
1. Se `vetorEnvio`, `relogio.aoReceber`.
2. Filtra participações com esse `txId`. Nenhuma: ABORT devolve `{ok:true}`; COMMIT devolve `{erro:'Transação desconhecida por este participante.'}` (o controller responde 409).
3. **`falhar('participante-antes-de-aplicar')`**.
4. Para cada uma PREPARADA: COMMIT com DEBITO faz `saldo -= valor; reservado -= valor`; COMMIT com CREDITO faz `saldo += valor`; estado COMMITADO. ABORT com DEBITO faz `reservado -= valor`; estado ABORTADO. Loga `2PC_<COMMIT|ABORT>_APLICADO`. As que não estão PREPARADAS são ignoradas (idempotência).
5. Um único `salvar()` (saldo, reserva e estado juntos). Devolve `{ok:true, vetorEnvio}`.

**`resolverEmDuvida()`** (a cada 3 s, com trava contra reentrada)
- Para cada participação PREPARADA: `GET <coordenador>/2pc/status/<txId>` com timeout de 2 s.
- Resposta COMMIT/ABORT: loga `2PC_RESOLVIDA_POR_CONSULTA` e chama `decidir`.
- Erro: loga `2PC_BLOQUEADA_AGUARDANDO_COORDENADOR` uma vez por txId.
- `iniciarResolucao()` roda uma vez na hora e depois periodicamente.

## 6.3 Rotas

Públicas: `POST /contas`, `GET /contas/:id`, `POST /contas/:id/depositar`, `POST /contas/:id/sacar`, `POST /transferencias`, `GET /bully/lider`.

Internas (exigem `x-token-interno`):

| Rota | Handler |
|---|---|
| `POST /bully/eleicao` | `bully.receberEleicao(origemId, vetorEnvio)`; devolve `{ok, vetorEnvio}` |
| `POST /bully/coordenador` | `bully.receberCoordenador(liderId, vetorEnvio)` |
| `POST /2pc/coordenar` | outra agência pede para a líder coordenar |
| `POST /2pc/preparar` | `participante.preparar(body)` |
| `POST /2pc/decidir` | `participante.decidir(body)`; 409 se erro |
| `GET /2pc/status/:txId` | `coordenador.statusDe(txId)` |
| `GET /2pc/transacoes` | `{coordenacoes, participacoes, vetor}` |

## 6.4 Correção do Bully

Com as 3 agências subindo juntas, uma que sobe antes se autoproclama líder, e o anúncio pode chegar a uma de id maior depois de ela já ter assumido. Nova regra em `receberCoordenador`: **se `liderId < idAgencia`, loga `LIDER_MENOR_REJEITADO` e inicia eleição** em vez de aceitar. Caso contrário, aceita e loga `LIDER_ANUNCIADO`. As mensagens do Bully passam a usar o cliente interno (com token).

## 6.5 Tarefa

Com as agências no ar, simular o coordenador à mão:

```powershell
$h = @{ "x-token-interno" = "troque-este-segredo" }
$corpo = '{"txId":"teste-1","operacao":{"tipo":"DEBITO","idConta":0,"valor":100},"coordenador":2}'
Invoke-RestMethod -Uri "http://localhost:4000/2pc/preparar" -Method Post -ContentType "application/json" -Headers $h -Body $corpo
Invoke-RestMethod -Uri "http://localhost:4000/contas/0" -Method Get
$d = '{"txId":"teste-1","decisao":"COMMIT"}'
Invoke-RestMethod -Uri "http://localhost:4000/2pc/decidir" -Method Post -ContentType "application/json" -Headers $h -Body $d
Invoke-RestMethod -Uri "http://localhost:4000/2pc/decidir" -Method Post -ContentType "application/json" -Headers $h -Body $d
Invoke-RestMethod -Uri "http://localhost:4000/contas/0" -Method Get
```

Repetir com `ABORT` em `teste-2`: a reserva é liberada e o saldo não muda.
Commit: `feat(2pc): participante com reserva de fundos, idempotencia e resolucao de duvida`.

## 6.6 Perguntas

1. Por que gravar a promessa antes de responder SIM? O que daria errado se gravasse depois?
2. O que é a operação ser idempotente aqui? Por que a rede a torna obrigatória?
3. Por que, depois de votar SIM, o participante não pode abortar sozinho (ex.: por timeout)?
4. Por que reservar na fase 1 em vez de debitar? O que aconteceria com duas transferências simultâneas da mesma conta sem reserva?
