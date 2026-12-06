# ICEIBank - Sprint 4: Preparação do ambiente

- Windows + PowerShell.
- Docker Desktop rodando (`docker --version`, `docker compose version`).
- Conta no LocalStack com auth token (desde 2026 é exigida até no plano gratuito Hobby; o GitHub Student Pack dá acesso ao plano de estudante). Não precisa conta AWS.
- O backend dos Sprints 1-3 é a base: reorganizar, não descartar.

## 4.1 Estrutura sugerida (referência Node; adaptar ao Java)

```
iceibank/
├── agencia/
│   ├── Dockerfile                 (novo)
│   ├── .dockerignore              (novo)
│   ├── transacoes.js              (novo - Parte E; pode ser script em outra linguagem)
│   └── src/...
│       ├── config                 (atualizado - tudo por variável de ambiente)
│       ├── middlewares/autenticacaoInterna (novo)
│       ├── controllers/contas     (atualizado - persiste em disco)
│       ├── controllers/transferencias (atualizado - usa o 2PC)
│       ├── controllers/protocolo  (novo - rotas do Bully e do 2PC)
│       └── services/
│           ├── armazenamento      (novo - estado durável)
│           ├── saldo              (novo)
│           ├── clienteInterno     (novo - HTTP com token interno)
│           ├── falhas             (novo - injeção de falhas)
│           ├── eventosNuvem       (novo - publica no SNS)
│           ├── participante       (novo)
│           ├── coordenador        (novo)
│           └── bullyService       (atualizado)
├── serverless/gerar-comprovante/index.mjs (novo - Lambda)
├── localstack/init.sh             (novo - cria os recursos)
├── docker-compose.yml             (novo)
├── .env                           (novo - NÃO versionar)
└── evidencias/sprint4/
```

Adicionar ao `.gitignore`: `.env`, `agencia/data/`, `serverless/build/`.

O roteiro assume as contas em `estado.contas`. O JWT das rotas públicas continua onde está (os exemplos o omitem só para ficarem curtos).

## 4.2 Evidências (prints reais, com `Get-Date` visível)

- `compose-up.png` - `docker compose ps` com as 3 agências no ar
- `persistencia-volume.png` - agência reiniciada (`docker compose restart`) mantendo o saldo
- `token-interno-401.png` - rota interna recusando chamada sem token
- `2pc-commit.png` - transferência entre agências concluída, logs com as duas fases
- `2pc-abort.png` - transferência abortada (saldo insuficiente) sem efeito residual
- `falha-participante.png` - queda de participante e resolução automática (8.2)
- `falha-coordenador.png` - queda do coordenador e recuperação (8.3)
- `bloqueio.png` - reserva presa com coordenador fora (8.5)
- `transacoes-js.png` - saída do script de transações
- `localstack-saude.png` - `/_localstack/health`
- `comprovante-s3-dynamo.png` - comprovante no S3 e registro no DynamoDB
- `api-comprovante.png` - consulta de comprovante pela API (segunda Lambda)
- `nuvem-fora-do-ar.png` - transferência concluindo com o LocalStack parado

## 4.3 Portas

Em containers, cada agência escuta 4000, 4001, 4002, mapeadas para o host.

## 4.4 Commits

Pequenos e incrementais. Mensagens sugeridas no fim de cada parte.
