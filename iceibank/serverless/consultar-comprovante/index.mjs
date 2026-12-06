import { S3Client, GetObjectCommand } from '@aws-sdk/client-s3';
import { DynamoDBClient } from '@aws-sdk/client-dynamodb';
import { DynamoDBDocumentClient, GetCommand } from '@aws-sdk/lib-dynamodb';

const BUCKET = process.env.BUCKET || 'iceibank-comprovantes';
const TABELA = process.env.TABELA || 'comprovantes';
const ENDPOINT = process.env.AWS_ENDPOINT_URL;
const FORMATO_TXID = /^[0-9a-fA-F-]{8,64}$/;

const s3 = new S3Client({ forcePathStyle: Boolean(ENDPOINT) });
const dynamo = DynamoDBDocumentClient.from(new DynamoDBClient({}));

function resposta(status, corpo) {
  return {
    statusCode: status,
    headers: { 'Content-Type': 'application/json', 'Access-Control-Allow-Origin': '*' },
    body: JSON.stringify(corpo),
  };
}

async function lerDoS3(txId) {
  try {
    const objeto = await s3.send(new GetObjectCommand({ Bucket: BUCKET, Key: `comprovantes/${txId}.json` }));
    return JSON.parse(await objeto.Body.transformToString());
  } catch (erro) {
    if (erro.name === 'NoSuchKey') return null;
    throw erro;
  }
}

export async function handler(event) {
  const txId = event?.pathParameters?.txId;
  if (!txId || !FORMATO_TXID.test(txId)) {
    return resposta(400, { erro: 'Informe um txId valido na rota /comprovantes/{txId}.' });
  }
  try {
    const { Item } = await dynamo.send(new GetCommand({ TableName: TABELA, Key: { txId } }));
    if (!Item) {
      return resposta(404, { erro: 'Comprovante nao encontrado.', txId });
    }
    const comprovante = await lerDoS3(txId);
    return resposta(200, { ...Item, mensagem: comprovante?.mensagem, decididaEm: comprovante?.decididaEm, comprovante });
  } catch (erro) {
    console.error('falha ao consultar', txId, erro);
    return resposta(500, { erro: 'Falha ao consultar o comprovante.', txId });
  }
}
