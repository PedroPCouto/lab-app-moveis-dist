# ICEIBank - Sprint 4: Parte F - Nuvem local com LocalStack (containers + serverless)

**Conceito:** IaaS (aluga a VM), containers gerenciados (entrega a imagem), serverless/FaaS (entrega uma função disparada por evento). As agências já são containers; agora entra uma parte serverless. O LocalStack emula as APIs da AWS: mesmo SDK e CLI, trocando o endpoint (`AWS_ENDPOINT_URL`).

## 10.1 Conta e token

Criar conta no LocalStack (plano Hobby gratuito, ou estudante via GitHub Student Pack), copiar o auth token e guardar em `.env` como `LOCALSTACK_AUTH_TOKEN`. Lambda, SQS, DynamoDB e API Gateway estavam em todos os planos quando o roteiro foi escrito; ECS só nos pagos. Serviço indisponível no plano: avisar o professor.

## 10.2 Arquitetura

```
cliente -> qualquer agência -> líder (Bully) coordena o 2PC
                                 | decide e grava em disco
                                 | (FORA do caminho crítico) publica evento
                                 v
                          SNS -> SQS -> Lambda "gerar-comprovante"
                                          |-> S3: comprovante JSON
                                          '-> DynamoDB: índice por txId
                                                  ^
cliente <- API Gateway <- Lambda "consultar-comprovante" (você implementa)
```

- A nuvem **não** está no caminho crítico: com o LocalStack fora, a transferência conclui; só o comprovante não sai. Publicação "melhor esforço", timeout curto.
- SQS entrega pelo menos uma vez: a Lambda precisa ser idempotente.
- Falha parcial do lote: só a mensagem que falhou volta (`batchItemFailures`).

## 10.3 Eventos de nuvem (na agência)

Ativo só se `SNS_TOPIC_ARN` estiver definido. Chamado pela coordenadora logo após gravar a decisão. Publica no tópico, com timeout de 2 s, sem lançar exceção:

```json
{ "txId": "...", "resultado": "COMMIT|ABORT", "idOrigem": 0, "idDestino": 1,
  "valor": 100, "coordenador": 2, "decididaEm": "ISO-8601" }
```

Sucesso loga `NUVEM_EVENTO_PUBLICADO`; falha loga `NUVEM_PUBLICACAO_FALHOU` com o nome do erro. Em Java: AWS SDK v2 (SNS) com endpoint de `AWS_ENDPOINT_URL`.

## 10.4 Lambda `gerar-comprovante` (referência Node)

```js
import { S3Client, PutObjectCommand } from '@aws-sdk/client-s3';
import { DynamoDBClient } from '@aws-sdk/client-dynamodb';
import { DynamoDBDocumentClient, PutCommand } from '@aws-sdk/lib-dynamodb';

const BUCKET = process.env.BUCKET || 'iceibank-comprovantes';
const TABELA = process.env.TABELA || 'comprovantes';
const ENDPOINT = process.env.AWS_ENDPOINT_URL;

const s3 = new S3Client({ forcePathStyle: Boolean(ENDPOINT) });
const dynamo = DynamoDBDocumentClient.from(new DynamoDBClient({}));

function lerEvento(corpo) {
  const externo = JSON.parse(corpo);
  return externo.Message ? JSON.parse(externo.Message) : externo;
}

export async function handler(event) {
  const falhas = [];
  for (const registro of event.Records) {
    try {
      const ev = lerEvento(registro.body);
      const comprovante = {
        ...ev,
        emitidoEm: new Date().toISOString(),
        mensagem: ev.resultado === 'COMMIT' ? 'Transferencia concluida.' : 'Transferencia nao realizada.',
      };
      await s3.send(new PutObjectCommand({
        Bucket: BUCKET,
        Key: `comprovantes/${ev.txId}.json`,
        Body: JSON.stringify(comprovante),
        ContentType: 'application/json',
      }));
      try {
        await dynamo.send(new PutCommand({
          TableName: TABELA,
          Item: { txId: ev.txId, resultado: ev.resultado, valor: ev.valor, idOrigem: ev.idOrigem, idDestino: ev.idDestino, emitidoEm: comprovante.emitidoEm },
          ConditionExpression: 'attribute_not_exists(txId)',
        }));
      } catch (erro) {
        if (erro.name !== 'ConditionalCheckFailedException') throw erro;
      }
    } catch (erro) {
      console.error('falha ao processar', registro.messageId, erro);
      falhas.push({ itemIdentifier: registro.messageId });
    }
  }
  return { batchItemFailures: falhas };
}
```

Pontos: `forcePathStyle` (S3 em endpoint local), `attribute_not_exists(txId)` (idempotência), `batchItemFailures`. O SDK v3 já vem no runtime Node da Lambda. A função pode ser em Node, Python ou Java.

## 10.5 `localstack/init.sh`

```sh
#!/bin/sh
set -e
CONTA=000000000000
REGIAO=us-east-1

awslocal sns create-topic --name iceibank-transferencias-concluidas
awslocal sqs create-queue --queue-name comprovantes
awslocal sns subscribe \
  --topic-arn arn:aws:sns:$REGIAO:$CONTA:iceibank-transferencias-concluidas \
  --protocol sqs \
  --notification-endpoint arn:aws:sqs:$REGIAO:$CONTA:comprovantes \
  --attributes RawMessageDelivery=true

awslocal s3 mb s3://iceibank-comprovantes
awslocal dynamodb create-table \
  --table-name comprovantes \
  --attribute-definitions AttributeName=txId,AttributeType=S \
  --key-schema AttributeName=txId,KeyType=HASH \
  --billing-mode PAY_PER_REQUEST

awslocal iam create-role \
  --role-name lambda-role \
  --assume-role-policy-document '{"Version":"2012-10-17","Statement":[{"Effect":"Allow","Principal":{"Service":"lambda.amazonaws.com"},"Action":"sts:AssumeRole"}]}'
awslocal lambda create-function \
  --function-name gerar-comprovante \
  --runtime nodejs20.x \
  --handler index.handler \
  --role arn:aws:iam::$CONTA:role/lambda-role \
  --zip-file fileb:///serverless/gerar-comprovante.zip \
  --environment "Variables={BUCKET=iceibank-comprovantes,TABELA=comprovantes}"
awslocal lambda create-event-source-mapping \
  --function-name gerar-comprovante \
  --event-source-arn arn:aws:sqs:$REGIAO:$CONTA:comprovantes \
  --batch-size 5 \
  --function-response-types ReportBatchItemFailures
```

O LocalStack não guarda estado entre reinícios: rodar o script a cada subida. O socket do Docker é montado porque o LocalStack cria containers para as Lambdas; `serverless/build` é montado em `/serverless` para achar o `.zip`.

## 10.6 Tarefa

1. Acrescentar ao `.env` (usar `.env.example` como modelo):
   ```
   LOCALSTACK_AUTH_TOKEN=cole-aqui-o-seu-token
   SNS_TOPIC_ARN=arn:aws:sns:us-east-1:000000000000:iceibank-transferencias-concluidas
   ```
2. Empacotar:
   ```powershell
   New-Item -ItemType Directory -Force -Path serverless/build
   Compress-Archive -Path serverless/gerar-comprovante/index.mjs -DestinationPath serverless/build/gerar-comprovante.zip -Force
   ```
3. `docker compose --profile nuvem up --build -d` e `Invoke-RestMethod -Uri "http://localhost:4566/_localstack/health"`.
4. `docker compose exec localstack sh /scripts/init.sh`.
5. Transferir e conferir (a primeira execução da Lambda demora):
   ```powershell
   docker compose exec localstack awslocal s3 ls s3://iceibank-comprovantes/comprovantes/
   docker compose exec localstack awslocal dynamodb scan --table-name comprovantes
   ```
6. Transferência abortada (saldo insuficiente) também gera comprovante com `ABORT`.
7. **Implementar `consultar-comprovante`** (sem código de exemplo): recebe um txId e devolve o comprovante; lê do DynamoDB e/ou S3; 404 se não existir; exposta por API Gateway do LocalStack; linguagem livre. Testar com um txId real.
8. Nuvem fora do caminho crítico: `docker compose stop localstack`, transferir; deve concluir, com `NUVEM_PUBLICACAO_FALHOU` no log da coordenadora. Subir o LocalStack de novo: o comprovante daquela transferência existe? Por quê?
9. Prints `localstack-saude.png`, `comprovante-s3-dynamo.png`, `api-comprovante.png`, `nuvem-fora-do-ar.png`.
10. Repetir pelo menos os cenários 2 e 3 da Parte D com `SNS_TOPIC_ARN` ativo, sem regressão.
11. Commit: `feat(nuvem): localstack com sns, sqs, lambda, s3 e dynamodb`.

## 10.7 Perguntas

1. Onde no código a `gerar-comprovante` é idempotente? Cenário concreto em que a mesma mensagem chega duas vezes.
2. Por que `batchItemFailures` em vez de lançar exceção? O que aconteceria com as outras mensagens do lote?
3. Se a coordenadora cair entre gravar a decisão e publicar o evento, o comprovante nunca sai (a recuperação não republica). É aceitável? Pesquisar o padrão outbox e descrever como aplicá-lo.
4. Containers para a coordenação, serverless para o comprovante: o que cada modelo facilita ou dificulta (escala, custo, estado, partida a frio)? Por que o 2PC seria má ideia dentro de uma função serverless?
5. Um aspecto em que a AWS real pode se comportar diferente do LocalStack (permissões, limites, latência, custos).
