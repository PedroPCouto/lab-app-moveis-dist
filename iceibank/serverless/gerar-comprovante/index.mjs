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
      if (!ev.txId || !ev.resultado) {
        throw new Error('evento sem txId ou resultado');
      }
      const comprovante = {
        ...ev,
        emitidoEm: new Date().toISOString(),
        mensagem: ev.resultado === 'COMMIT' ? 'Transferencia concluida.' : 'Transferencia nao realizada.',
      };
      await s3.send(
        new PutObjectCommand({
          Bucket: BUCKET,
          Key: `comprovantes/${ev.txId}.json`,
          Body: JSON.stringify(comprovante),
          ContentType: 'application/json',
        })
      );
      try {
        await dynamo.send(
          new PutCommand({
            TableName: TABELA,
            Item: {
              txId: ev.txId,
              resultado: ev.resultado,
              valor: ev.valor,
              idOrigem: ev.idOrigem,
              idDestino: ev.idDestino,
              coordenador: ev.coordenador,
              emitidoEm: comprovante.emitidoEm,
            },
            ConditionExpression: 'attribute_not_exists(txId)',
          })
        );
        console.log('comprovante emitido', ev.txId, ev.resultado);
      } catch (erro) {
        if (erro.name !== 'ConditionalCheckFailedException') throw erro;
        console.log('mensagem repetida ignorada', ev.txId);
      }
    } catch (erro) {
      console.error('falha ao processar', registro.messageId, erro);
      falhas.push({ itemIdentifier: registro.messageId });
    }
  }
  return { batchItemFailures: falhas };
}
