# ICEIBank - Sprint 4: Parte A - Persistência, containers e rotas internas protegidas

**Conceito:** quem vota SIM no 2PC promete conseguir aplicar a operação. A promessa precisa estar em disco antes do voto. Escrita segura: arquivo temporário, fsync, rename atômico. O disco do container é efêmero, então o estado fica num volume.

## 5.1 Configuração por variável de ambiente

| Variável | Uso |
|---|---|
| `AGENCIA_ID` | 0, 1 ou 2 (obrigatória) |
| `PORTA_BASE` | padrão 4000; agência `i` escuta `PORTA_BASE + i` |
| `AGENCIAS_HOSTS` | padrão `localhost,localhost,localhost`; no compose `agencia-0,agencia-1,agencia-2` |
| `AGENCIA_URL_<id>` | sobrescreve a URL completa de uma agência |
| `DATA_DIR` | onde ficam estado e logs (no container: `/dados`) |
| `TOKEN_INTERNO` | segredo compartilhado; a agência sai com erro se vazio |
| `FALHA_2PC` | ponto de falha injetada (Parte D) |
| `SNS_TOPIC_ARN`, `AWS_ENDPOINT_URL`, `AWS_REGION`, `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY` | Parte F |

Agência responsável por uma conta: `idConta % 3`. Ids das contas de uma agência: `idAgencia`, `idAgencia+3`, `idAgencia+6`...

## 5.2 Estado durável (`armazenamento`)

Um único arquivo por agência, `DATA_DIR/estado-agencia-<id>.json`, com três mapas: `contas`, `coordenacoes` e `participacoes`. Saldo e estado da transação são gravados juntos: ou os dois, ou nenhum. `salvar()` escreve em `<arquivo>.tmp`, faz fsync, fecha e renomeia para o definitivo. `carregar()` no construtor, se o arquivo existir.

## 5.3 Saldo disponível

`saldoDisponivel(conta) = conta.saldo - conta.reservado`. Um débito com voto SIM reserva o valor: ele continua no saldo, mas não pode ser gasto.

## 5.4 Contas (atualizado)

- Conta: `{id, titular, saldo, reservado}`. A visão devolvida inclui `reservado` e `disponivel`.
- Todo endpoint que muda saldo chama `estado.salvar()`.
- O saque usa o `saldoDisponivel` (422 "Saldo insuficiente.").
- `POST /contas` com `{titular, saldoInicial}` devolve 201. `GET /contas/:id` devolve 404 se a conta não existir.

## 5.5 Rotas internas protegidas

- Cabeçalho `x-token-interno` comparado com `TOKEN_INTERNO`. Sem ele, 401 `{erro: 'Token interno ausente ou inválido.'}`.
- Cliente HTTP interno anexa o cabeçalho em toda chamada entre agências (Bully e 2PC).
- `GET /bully/lider` **continua público**: o app Flutter usa.

## 5.6 Dockerfile (referência Node)

```dockerfile
FROM node:22-alpine
WORKDIR /app
COPY package*.json ./
RUN npm ci --omit=dev
COPY src ./src
ENV DATA_DIR=/dados
VOLUME /dados
CMD ["node", "src/app.js"]
```

`.dockerignore`: `node_modules`, `data`, `test`, `*.log`. Em Java: `eclipse-temurin` + `java -jar`.

## 5.7 docker-compose.yml (referência)

```yaml
services:
  agencia-0:
    build: ./agencia
    environment: &comum
      AGENCIA_ID: "0"
      FALHA_2PC: "${FALHA_2PC_0:-}"
      TOKEN_INTERNO: ${TOKEN_INTERNO:?defina TOKEN_INTERNO no arquivo .env}
      PORTA_BASE: "4000"
      AGENCIAS_HOSTS: agencia-0,agencia-1,agencia-2
      AWS_ENDPOINT_URL: http://localstack:4566
      AWS_REGION: us-east-1
      AWS_ACCESS_KEY_ID: test
      AWS_SECRET_ACCESS_KEY: test
      SNS_TOPIC_ARN: ${SNS_TOPIC_ARN:-}
    ports: ["4000:4000"]
    volumes: ["dados-0:/dados"]
    restart: on-failure
  agencia-1:
    build: ./agencia
    environment:
      <<: *comum
      AGENCIA_ID: "1"
      FALHA_2PC: "${FALHA_2PC_1:-}"
    ports: ["4001:4001"]
    volumes: ["dados-1:/dados"]
    restart: on-failure
  agencia-2:
    build: ./agencia
    environment:
      <<: *comum
      AGENCIA_ID: "2"
      FALHA_2PC: "${FALHA_2PC_2:-}"
    ports: ["4002:4002"]
    volumes: ["dados-2:/dados"]
    restart: on-failure
  localstack:
    profiles: ["nuvem"]
    image: localstack/localstack
    ports: ["4566:4566"]
    environment:
      LOCALSTACK_AUTH_TOKEN: ${LOCALSTACK_AUTH_TOKEN:-}
    volumes:
      - /var/run/docker.sock:/var/run/docker.sock
      - ./localstack:/scripts:ro
      - ./serverless/build:/serverless:ro

volumes:
  dados-0:
  dados-1:
  dados-2:
```

`.env` (não versionar): `TOKEN_INTERNO=troque-este-segredo`. A Parte F acrescenta duas linhas.

- Cada agência tem seu volume nomeado montado em `/dados`.
- `restart: on-failure` faz a queda injetada virar recuperação automática.
- O `localstack` está no profile `nuvem`: não sobe no `up` comum.

## 5.8 Inicialização da agência (ordem importa)

1. Valida `AGENCIA_ID` e `TOKEN_INTERNO` (sai com erro se inválidos).
2. Cria estado durável, relógio vetorial, log de eventos, Bully, eventos de nuvem, coordenador e participante.
3. **`coordenador.recuperar()` antes de aceitar requisições.**
4. Sobe o servidor e, ao ficar no ar: `participante.iniciarResolucao()`, `coordenador.iniciarReentrega()`, `bully.iniciarEleicao()`, `bully.iniciarHeartbeat()`.

## 5.9 Tarefa

1. Reorganizar o backend e atualizar config, armazenamento, saldo e contas.
2. `docker compose up --build`.
3. Criar uma conta em cada agência e consultar:
   ```powershell
   Invoke-RestMethod -Uri "http://localhost:4000/contas" -Method Post -ContentType "application/json" -Body '{"titular":"Ana","saldoInicial":1000}'
   Invoke-RestMethod -Uri "http://localhost:4000/contas/0" -Method Get
   ```
4. `docker compose restart agencia-0` e confirmar que a conta continua.
5. `GET /2pc/transacoes` sem token: 401; com `-Headers @{ "x-token-interno" = "troque-este-segredo" }`: 200.
6. Prints `compose-up.png`, `persistencia-volume.png`, `token-interno-401.png`.
7. Commit: `feat(sprint4): persistencia atomica, containers e rotas internas protegidas`.

## 5.10 Perguntas

1. Por que gravar num temporário e renomear em vez de sobrescrever? O que ficaria no disco se a agência caísse no meio de uma escrita direta?
2. Sem o volume, após `docker compose down` + `up`, o que acontece com as contas? Se um participante perdesse o disco no meio de um 2PC, o que ele esqueceria e que problema causaria?
3. O relógio vetorial não é persistido e volta a `[0,0,0]`. Isso pode violar a causalidade nos logs? Cenário concreto e correção simples.
4. Limites do token interno compartilhado. O que seria mais robusto (TLS mútuo, rede privada)?
