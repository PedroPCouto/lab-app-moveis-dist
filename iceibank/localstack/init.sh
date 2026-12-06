#!/bin/sh
set -e
CONTA=000000000000
REGIAO=us-east-1
API_ID=iceibank
VARIAVEIS="Variables={BUCKET=iceibank-comprovantes,TABELA=comprovantes}"

echo "Criando topico SNS, fila SQS (com fila de mensagens mortas) e a inscricao entre eles..."
awslocal sns create-topic --name iceibank-transferencias-concluidas
awslocal sqs create-queue --queue-name comprovantes-dlq
awslocal sqs create-queue --queue-name comprovantes \
  --attributes "{\"RedrivePolicy\":\"{\\\"deadLetterTargetArn\\\":\\\"arn:aws:sqs:$REGIAO:$CONTA:comprovantes-dlq\\\",\\\"maxReceiveCount\\\":\\\"3\\\"}\"}"
awslocal sns subscribe \
  --topic-arn arn:aws:sns:$REGIAO:$CONTA:iceibank-transferencias-concluidas \
  --protocol sqs \
  --notification-endpoint arn:aws:sqs:$REGIAO:$CONTA:comprovantes \
  --attributes RawMessageDelivery=true

echo "Criando bucket S3 e tabela DynamoDB..."
awslocal s3 mb s3://iceibank-comprovantes
awslocal dynamodb create-table \
  --table-name comprovantes \
  --attribute-definitions AttributeName=txId,AttributeType=S \
  --key-schema AttributeName=txId,KeyType=HASH \
  --billing-mode PAY_PER_REQUEST

echo "Criando o papel (IAM) e as funcoes Lambda..."
awslocal iam create-role \
  --role-name lambda-role \
  --assume-role-policy-document '{"Version":"2012-10-17","Statement":[{"Effect":"Allow","Principal":{"Service":"lambda.amazonaws.com"},"Action":"sts:AssumeRole"}]}'
for FUNCAO in gerar-comprovante consultar-comprovante; do
  awslocal lambda create-function \
    --function-name $FUNCAO \
    --runtime nodejs22.x \
    --handler index.handler \
    --timeout 10 \
    --role arn:aws:iam::$CONTA:role/lambda-role \
    --zip-file fileb:///serverless/$FUNCAO.zip \
    --environment "$VARIAVEIS"
  awslocal lambda wait function-active-v2 --function-name $FUNCAO
done

echo "Ligando a fila a gerar-comprovante..."
awslocal lambda create-event-source-mapping \
  --function-name gerar-comprovante \
  --event-source-arn arn:aws:sqs:$REGIAO:$CONTA:comprovantes \
  --batch-size 5 \
  --function-response-types ReportBatchItemFailures

echo "Expondo consultar-comprovante no API Gateway (GET /comprovantes/{txId})..."
awslocal apigateway create-rest-api --name iceibank-comprovantes --tags "{\"_custom_id_\":\"$API_ID\"}"
RAIZ=$(awslocal apigateway get-resources --rest-api-id $API_ID --query 'items[?path==`/`].id' --output text)
RECURSO=$(awslocal apigateway create-resource --rest-api-id $API_ID --parent-id "$RAIZ" --path-part comprovantes --query id --output text)
RECURSO_TX=$(awslocal apigateway create-resource --rest-api-id $API_ID --parent-id "$RECURSO" --path-part '{txId}' --query id --output text)
awslocal apigateway put-method \
  --rest-api-id $API_ID --resource-id "$RECURSO_TX" --http-method GET \
  --authorization-type NONE --request-parameters method.request.path.txId=true
awslocal apigateway put-integration \
  --rest-api-id $API_ID --resource-id "$RECURSO_TX" --http-method GET \
  --type AWS_PROXY --integration-http-method POST \
  --uri arn:aws:apigateway:$REGIAO:lambda:path/2015-03-31/functions/arn:aws:lambda:$REGIAO:$CONTA:function:consultar-comprovante/invocations
awslocal lambda add-permission \
  --function-name consultar-comprovante --statement-id apigateway \
  --action lambda:InvokeFunction --principal apigateway.amazonaws.com \
  --source-arn "arn:aws:execute-api:$REGIAO:$CONTA:$API_ID/*/GET/comprovantes/*"
awslocal apigateway create-deployment --rest-api-id $API_ID --stage-name dev

echo "Pronto. Consulta: http://localhost:4566/restapis/$API_ID/dev/_user_request_/comprovantes/<txId>"
