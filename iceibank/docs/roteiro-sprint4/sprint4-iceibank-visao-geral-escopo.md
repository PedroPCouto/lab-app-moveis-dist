# ICEIBank - Sprint 4: Visão geral e escopo

Fonte: Canvas, módulo "Sprint 4" (Roteiro, Escopo, Preparação, Partes A-F e tarefa "Sprint 4").

- Unidade: U5 - Computação em Nuvem. Tecnologia: Containers. Conceito: transações distribuídas (2PC/Saga).
- Valor: 20 pontos. Projeto individual.
- **Prazo: domingo 06/12/2026, 23:59** (entrega por URL).
- O código de exemplo do roteiro é Node.js/Express, só referência. O backend continua na linguagem do Sprint 1 (aqui: Java/Spring). A seção 11 orienta a adaptação (ver `sprint4-iceibank-adaptacao-checklist-avaliacao.md`).
- O roteiro avisa que **não** foram testados de ponta a ponta: o build das imagens Docker/`docker compose up` e a Parte F num LocalStack real (só contra o moto). Falhas nessas partes podem ser erro do roteiro: avisar o professor.
- Uso de IA permitido com declaração na entrega e capacidade de explicar o código.

| Sprint | Unidade | Tecnologia | Conceito |
|---|---|---|---|
| 1 | U2 - Web | API REST / MVC | Relógio de Lamport |
| 2 | U3 - Comunicação indireta | Mensageria / Pub-Sub | Relógio vetorial |
| 3 | U4 - Móvel | App Flutter | Consenso (eleição de líder) |
| 4 | U5 - Nuvem | Containers | Transações distribuídas (2PC/Saga) |

## O problema

Desde o Sprint 1, uma transferência entre agências debita a origem e só depois publica a mensagem de crédito no RabbitMQ (Sprint 2). Se a agência cair ou a mensagem se perder entre as duas etapas, o dinheiro some. O Sprint 4 resolve isso com **Two-Phase Commit (2PC)**. A **líder do Bully coordena** cada transferência. As agências do débito e do crédito são as **participantes**.

## O que o sprint entrega

- Estado das agências (contas, reservas e transações) persistido em disco de forma atômica.
- As 3 agências em containers Docker, com docker compose, volumes e reinício automático.
- 2PC completo: votação, decisão, reserva de fundos e idempotência.
- Recuperação após falhas: do coordenador (aborto presumido) e dos participantes (consulta ao coordenador).
- Rotas internas (Bully e 2PC) protegidas por segredo compartilhado.
- Testes de falha reproduzíveis, com injeção de quedas em pontos exatos.
- Script que mostra o estado das transações em cada agência.
- Nuvem local com LocalStack: SNS, SQS, Lambda, S3 e DynamoDB emitem o comprovante de cada transferência.

## O que NÃO resolve (de propósito)

- O bloqueio do 2PC: se o coordenador cai depois dos votos SIM, os participantes ficam em dúvida e o dinheiro reservado fica preso (provocado na Parte D).
- A líder como ponto único de falha: transações em andamento são resolvidas na recuperação, não pela nova líder.
- Persistência de produção: gravar o arquivo inteiro a cada mudança é simplificação didática.
- O relógio vetorial reinicia em zero ao reiniciar (Pergunta 3 da Parte A).

## 2.1 Funcionalidade adicional (obrigatória)

Documentar no `RESPOSTAS.md`, com print em `evidencias/sprint4/` e commit próprio. Exemplos:

- Saga com compensação (debita; credita; se falhar, estorna), selecionável por parâmetro, comparando com o 2PC.
- Dead-letter queue na fila SQS (ou no RabbitMQ).
- Padrão outbox para não perder evento de comprovante (Pergunta 3 da Parte F).
- Implantação na AWS real.
- Agências no ECS emulado (se o plano do LocalStack incluir).
- Timeouts configuráveis por variáveis de ambiente (prazo do voto, reentrega, resolução de dúvida).
- `GET /saude` público usado num healthcheck do docker compose.

## 2.2 Linguagens e app

O app Flutter não muda, mas não pode quebrar: a transferência agora passa pelo 2PC, pode demorar mais ou voltar `422` (abortada). Confirmar que o app trata isso.
