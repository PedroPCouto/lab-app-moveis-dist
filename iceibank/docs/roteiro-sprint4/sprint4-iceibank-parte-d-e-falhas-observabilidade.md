# ICEIBank - Sprint 4: Partes D e E - Testes de falha e observabilidade

## Parte D - Testes de falha

**Invariante:** a soma dos saldos de todas as contas nunca muda e, depois que tudo se acalma, nenhuma reserva fica presa.

| Ponto (`FALHA_2PC`) | Onde cai | Agência |
|---|---|---|
| `participante-apos-votar` | depois de gravar o voto SIM, antes de responder | participante |
| `participante-antes-de-aplicar` | ao receber a decisão, antes de aplicar | participante |
| `coordenador-antes-de-decidir` | depois da fase 1, antes de gravar a decisão | líder |
| `coordenador-apos-decidir` | depois de gravar a decisão, antes de entregar | líder |

```powershell
docker compose down
$env:FALHA_2PC_0 = "participante-apos-votar"
docker compose up -d
```

Cada ponto dispara uma vez (marcador no volume). Para repetir: `docker compose exec agencia-0 sh -c "rm -f /dados/falha-*"`. Ao terminar: `Remove-Item Env:FALHA_2PC_0` e recriar os containers. Antes de cada cenário, anotar a soma dos saldos.

1. **Participante fora do ar na fase 1:** `docker compose stop agencia-1`, transferir para uma conta dela. Esperado: ABORT por timeout, reserva do débito liberada. Depois `docker compose start agencia-1`.
2. **Participante cai depois de votar** (`participante-apos-votar`): o coordenador conta NAO e decide ABORT. O participante reinicia em dúvida, pergunta e aplica o ABORT (`2PC_RESOLVIDA_POR_CONSULTA`). Sem reserva presa, saldos inalterados. Print `falha-participante.png`.
3. **Coordenador cai antes de decidir** (`coordenador-antes-de-decidir`, na líder, normalmente a 2): participantes votaram SIM, com dinheiro reservado. A líder reinicia, `recuperar()` loga `2PC_ABORTO_PRESUMIDO`, os participantes perguntam, recebem ABORT e liberam. Print `falha-coordenador.png`.
4. **Coordenador cai depois de decidir COMMIT** (`coordenador-apos-decidir`): ao reiniciar, entrega o COMMIT e a transferência se completa, **mesmo com o cliente tendo recebido erro (503)**. Anotar para a Pergunta 3.
5. **Bloqueio do 2PC:** repetir o 3 sem deixar o coordenador voltar (`docker compose stop agencia-2` logo após a queda). Observar `2PC_BLOQUEADA_AGUARDANDO_COORDENADOR`, `GET /contas/:id` com `reservado > 0` e `disponivel < saldo`, e saque do valor reservado recusado (422). Depois `docker compose start agencia-2` e ver o bloqueio terminar. Print `bloqueio.png`.

**Tarefa:** para cada cenário, registrar no `RESPOSTAS.md` o que foi feito, o esperado, o observado (trecho de log) e se o invariante se manteve. Comportamento inesperado deve ser investigado e documentado, não escondido.
Commit: `test(2pc): cenarios de falha de participante e coordenador, e bloqueio`.

**Perguntas:**
1. No cenário 2, o coordenador decidiu ABORT por timeout, mas o participante votou SIM em disco. Por que não há inconsistência? Quem vence e como o participante descobre?
2. No cenário 5 o dinheiro fica preso. É falha de safety ou de liveness? Justifique.
3. No cenário 4 o cliente recebeu erro e a transferência se completou. É aceitável para um banco? O que a API poderia oferecer? (Dica: o comprovante por txId da Parte F.)
4. Se a líder cair e o Bully eleger outra, quem resolve as transações em andamento da antiga? O código cobre isso? O que faltaria?

## Parte E - Observabilidade (`transacoes.js`)

Script que percorre as 3 agências, chama `GET /2pc/transacoes` com `x-token-interno` (timeout de 2 s) e imprime:

```
=== Agência <id> (<url>) ===
  [coordenador] <txId[0..8]>  estado=<estado>  decisao=<decisao>
  [participante] <txId[0..8]>  <tipo> conta <idConta> valor <valor>  estado=<estado>
  (nenhuma transação)        se não houver nenhuma
  resposta <status> (token interno correto?)   se não-2xx
  fora do ar                 se erro de conexão
```

Uso: `$env:TOKEN_INTERNO = "troque-este-segredo"; node transacoes.js`

**Tarefa:** rodar depois de uma transferência bem-sucedida (quem é o coordenador, que estados aparecem) e durante o bloqueio (estado dos participantes e do coordenador). Print `transacoes-js.png`.
Commit: `feat(observabilidade): script de estado das transacoes 2pc`.

**Perguntas:**
1. O estado das transações só cresce. Isso é problema num sistema real? Que política de limpeza você proporia, com que cuidado em relação ao aborto presumido?
2. Em que situação o relógio vetorial nos logs ajuda a entender uma falha do 2PC que o horário de parede não ajudaria?
