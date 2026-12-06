const { test, expect } = require('@playwright/test');
const fs = require('fs');
const path = require('path');
const { exec } = require('child_process');

const RAIZ = path.resolve(__dirname, '..');
const PASTA_VIDEOS = path.join(RAIZ, 'evidencias', 'sprint4', 'videos');
const LARGURA = 1600;
const ALTURA = 900;
const PAINEL = 'http://localhost:5700/painel-sprint4.html';
const FRONTEND = 'http://localhost:5500';
const API_COMPROVANTES = 'http://localhost:4566/restapis/iceibank/dev/_user_request_/comprovantes';
const url = (id) => `http://localhost:${4000 + id}`;

function valorDoEnv(chave) {
  const linha = fs.readFileSync(path.join(RAIZ, '.env'), 'utf8').split(/\r?\n/).find((l) => l.startsWith(`${chave}=`));
  return linha ? linha.slice(chave.length + 1).trim() : '';
}

const TOKEN = valorDoEnv('TOKEN_INTERNO');

function scriptDaLegenda(titulo) {
  const montar = () => {
    if (document.getElementById('__legenda')) return;
    const caixa = document.createElement('div');
    caixa.id = '__legenda';
    caixa.style.cssText = 'position:fixed;left:0;right:0;bottom:0;z-index:99999;pointer-events:none;'
      + 'background:rgba(2,6,23,.95);border-top:2px solid #fbbf24;padding:10px 18px;'
      + 'font:600 17px/1.45 Consolas,"Cascadia Code",monospace;color:#fbbf24;white-space:pre-wrap';
    const relogio = document.createElement('div');
    relogio.style.cssText = 'color:#94a3b8;font-weight:400;font-size:12px;margin-bottom:2px';
    const texto = document.createElement('div');
    texto.id = '__legendaTexto';
    texto.textContent = sessionStorage.getItem('__legenda') || '';
    caixa.append(relogio, texto);
    document.body.appendChild(caixa);
    const tic = () => { relogio.textContent = titulo + '   |   ' + new Date().toLocaleString('pt-BR'); };
    tic();
    setInterval(tic, 500);
  };
  window.__legendar = (t) => {
    sessionStorage.setItem('__legenda', t);
    const e = document.getElementById('__legendaTexto');
    if (e) e.textContent = t;
  };
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', montar);
  else montar();
}

const esperarMs = (ms) => new Promise((r) => setTimeout(r, ms));

async function esperar(condicao, descricao, ms = 90_000) {
  const fim = Date.now() + ms;
  while (Date.now() < fim) {
    try { if (await condicao()) return; } catch {}
    await esperarMs(500);
  }
  throw new Error(`Tempo esgotado esperando: ${descricao}`);
}

async function http(metodo, endereco, { corpo, cabecalhos = {}, timeout = 30_000 } = {}) {
  try {
    const resp = await fetch(endereco, {
      method: metodo,
      headers: { 'Content-Type': 'application/json', ...cabecalhos },
      body: corpo === undefined ? undefined : JSON.stringify(corpo),
      signal: AbortSignal.timeout(timeout),
    });
    const texto = await resp.text();
    let json = null;
    try { json = JSON.parse(texto); } catch {}
    return { status: resp.status, texto, json };
  } catch (erro) {
    return { status: 0, texto: String(erro.cause?.code || erro.name), json: null };
  }
}

function rodar(comando, env = {}) {
  return new Promise((resolve) => {
    exec(comando, { cwd: RAIZ, env: { ...process.env, ...env }, maxBuffer: 8 * 1024 * 1024 }, (erro, stdout, stderr) => {
      const linhas = `${stdout}\n${stderr}`.split(/\r?\n/).filter((l) => l.trim()
        && !/awslocal' (is deprecated|no longer)|lstk|^=+$|Get started with|Switch your scripts|^Continuing with|docs\.localstack\.cloud/.test(l));
      resolve({ codigo: erro ? erro.code : 0, linhas });
    });
  });
}

let pagina;
let jwt;
let comprovantesNoDynamo = null;
let atualizando = false;

async function terminal(linhas) {
  if (!pagina.url().startsWith(PAINEL)) return;
  await pagina.evaluate((l) => window.__terminal(l), linhas).catch(() => {});
}

async function comando(texto, real = texto, env = {}, maxLinhas = 12) {
  await terminal([{ texto: `PS> ${texto}`, tipo: 'cmd' }]);
  const r = await rodar(real, env);
  await terminal(r.linhas.slice(0, maxLinhas).map((t) => ({ texto: t })));
  return r;
}

async function mostrarHttp(rotulo, r) {
  await terminal([
    { texto: `PS> ${rotulo}`, tipo: 'cmd' },
    { texto: `HTTP ${r.status} ${r.texto.slice(0, 260)}`, tipo: r.status >= 200 && r.status < 300 ? 'ok' : 'erro' },
  ]);
}

async function legendar(texto, pausaMs = 3500) {
  await pagina.evaluate((t) => window.__legendar(t), texto).catch(() => {});
  await esperarMs(pausaMs);
}

async function coletar() {
  const agencias = await Promise.all([0, 1, 2].map(async (id) => {
    const saude = await http('GET', `${url(id)}/saude`, { timeout: 1500 });
    if (saude.status !== 200) return { noAr: false };
    const t = await http('GET', `${url(id)}/2pc/transacoes`, { cabecalhos: { 'x-token-interno': TOKEN }, timeout: 2000 });
    if (t.status !== 200) return { noAr: false, motivo: `HTTP ${t.status}` };
    return { noAr: true, ...t.json };
  }));
  const saudeNuvem = await http('GET', 'http://localhost:4566/_localstack/health', { timeout: 1500 });
  const servicos = {};
  if (saudeNuvem.json) {
    for (const s of ['sns', 'sqs', 'lambda', 's3', 'dynamodb', 'apigateway']) servicos[s] = saudeNuvem.json.services?.[s];
  }
  const nuvem = saudeNuvem.status === 200
    ? { noAr: true, versao: saudeNuvem.json?.version, servicos, comprovantes: comprovantesNoDynamo }
    : { noAr: false };
  let soma = null;
  if (agencias.every((a) => a.noAr)) {
    let saldos = 0;
    let reservas = 0;
    for (const a of agencias) for (const c of a.contas) { saldos += Number(c.saldo); reservas += Number(c.reservado); }
    soma = { saldos, reservas, observacao: reservas > 0 ? 'dinheiro reservado por transacao em andamento' : 'invariante: a soma nunca muda' };
  }
  return { agencias, nuvem, soma };
}

async function atualizarPainel() {
  if (atualizando || !pagina || pagina.isClosed() || !pagina.url().startsWith(PAINEL)) return;
  atualizando = true;
  try {
    const dados = await coletar();
    if (pagina.url().startsWith(PAINEL)) await pagina.evaluate((d) => window.__atualizar(d), dados);
  } catch {
  } finally {
    atualizando = false;
  }
}

async function liderEm(id) {
  const r = await http('GET', `${url(id)}/bully/lider`, { timeout: 1500 });
  return r.json?.liderAtual;
}

async function esperarLider2() {
  await esperar(async () => (await Promise.all([0, 1, 2].map(liderEm))).every((l) => l === 2), 'as 3 agencias reconhecerem a lider 2');
}

async function semDuvida() {
  for (const id of [0, 1]) {
    const t = await http('GET', `${url(id)}/2pc/transacoes`, { cabecalhos: { 'x-token-interno': TOKEN }, timeout: 2000 });
    if (t.status !== 200 || t.json.participacoes.some((p) => p.estado === 'PREPARADO')) return false;
  }
  return true;
}

async function transferirPelaApi(origem, destino, valor) {
  return http('POST', `${url(origem % 3)}/transferencias`, {
    corpo: { idOrigem: origem, idDestino: destino, valor },
    cabecalhos: { Authorization: `Bearer ${jwt}` },
  });
}

async function contarComprovantes() {
  const r = await rodar('docker compose exec -T localstack awslocal dynamodb scan --table-name comprovantes --select COUNT --output json');
  const m = r.linhas.join('').match(/"Count":\s*(\d+)/);
  comprovantesNoDynamo = m ? Number(m[1]) : comprovantesNoDynamo;
}

async function mostrarComprovante(txId, ms = 90_000) {
  let r;
  await esperar(async () => {
    r = await http('GET', `${API_COMPROVANTES}/${txId}`, { timeout: 5000 });
    return r.status === 200;
  }, `comprovante ${txId}`, ms);
  const { comprovante, ...indice } = r.json;
  await pagina.evaluate((t) => window.__comprovante(t), `GET /comprovantes/${curtoTx(txId)}...  ->  HTTP 200\n\n${JSON.stringify(indice, null, 2)}`);
  await contarComprovantes();
}

const curtoTx = (t) => String(t).slice(0, 8);

async function recriarAgencia2(falha) {
  await rodar('docker compose exec -T agencia-2 sh -c "rm -f /dados/falha-*"');
  const texto = falha ? `$env:FALHA_2PC_2 = '${falha}'; docker compose up -d agencia-2` : 'docker compose up -d agencia-2   # sem falha injetada';
  await comando(texto, 'docker compose up -d agencia-2', { FALHA_2PC_2: falha || '' }, 4);
  await esperar(async () => (await http('GET', `${url(2)}/saude`, { timeout: 1500 })).status === 200, 'agencia 2 subir');
  await esperarLider2();
}

test.describe.configure({ mode: 'serial' });

test('Sprint 4 - apresentacao: 2PC, falhas, observabilidade e nuvem local', async ({ browser }) => {
  test.setTimeout(25 * 60 * 1000);
  expect(TOKEN, 'TOKEN_INTERNO no .env').not.toBe('');
  fs.mkdirSync(PASTA_VIDEOS, { recursive: true });

  const contexto = await browser.newContext({
    viewport: { width: LARGURA, height: ALTURA },
    recordVideo: { dir: path.join(__dirname, 'resultados-sprint4'), size: { width: LARGURA, height: ALTURA } },
    locale: 'pt-BR',
  });
  await contexto.addInitScript(scriptDaLegenda, 'ICEIBank - Sprint 4');
  pagina = await contexto.newPage();

  const login = await http('POST', `${url(0)}/auth/login`, { corpo: { usuario: 'ana', senha: 'ana123' } });
  jwt = login.json.token;
  await esperarLider2();
  await contarComprovantes();

  await pagina.goto(PAINEL);
  await atualizarPainel();
  const relogio = setInterval(atualizarPainel, 1000);

  try {
    await legendar('SPRINT 4 - Transacoes distribuidas (2PC), containers e nuvem local\n'
      + 'As 3 agencias rodam em containers (docker compose). A lider eleita pelo Bully (agencia 2, em amarelo)\n'
      + 'agora COORDENA cada transferencia entre agencias com Two-Phase Commit.', 6000);
    await comando('docker compose --profile nuvem ps --format "table {{.Service}}\\t{{.Status}}"',
      'docker compose --profile nuvem ps --format "table {{.Service}}\t{{.Status}}"', {}, 6);
    await legendar('Acima: estado de cada agencia lido ao vivo de /saude e /2pc/transacoes (saldos, reservas, transacoes).\n'
      + 'A direita, o LocalStack: emulador da AWS com SNS, SQS, Lambda, S3, DynamoDB e API Gateway.', 6000);

    await legendar('PARTE A - Persistencia: o estado fica em disco (escrita atomica) num volume Docker.\n'
      + 'Vamos reiniciar a agencia 0 e conferir que as contas continuam la.', 4000);
    await comando('docker compose restart agencia-0', 'docker compose restart agencia-0', {}, 3);
    await esperar(async () => (await http('GET', `${url(0)}/saude`, { timeout: 1500 })).status === 200, 'agencia 0 voltar');
    await esperarMs(2500);
    await legendar('A agencia 0 voltou com o mesmo saldo e o relogio vetorial continuou de onde parou:\n'
      + 'estado-agencia-0.json e o log de eventos ficam no volume dados-0 (/dados).', 5500);

    await legendar('PARTE A - Rotas internas (Bully e 2PC) exigem o segredo compartilhado x-token-interno.', 2500);
    await mostrarHttp('Invoke-RestMethod http://localhost:4000/2pc/transacoes   # sem o token', await http('GET', `${url(0)}/2pc/transacoes`));
    await mostrarHttp("Invoke-RestMethod -Method Post http://localhost:4000/2pc/preparar -Body '{...CREDITO 1000000...}'   # sem o token",
      await http('POST', `${url(0)}/2pc/preparar`, { corpo: { txId: 'ataque', operacao: { tipo: 'CREDITO', idConta: 0, valor: 1000000 }, coordenador: 2 } }));
    const comToken = await http('GET', `${url(0)}/2pc/transacoes`, { cabecalhos: { 'x-token-interno': TOKEN } });
    await mostrarHttp('Invoke-RestMethod http://localhost:4000/2pc/transacoes -Headers $tokenInterno   # token lido do .env', { status: comToken.status, texto: `{agencia:${comToken.json.agencia}, lider:${comToken.json.lider}, ...}` });
    await mostrarHttp('Invoke-RestMethod http://localhost:4000/bully/lider   # continua publica: o app usa', await http('GET', `${url(0)}/bully/lider`));
    await legendar('Sem o token: 401 (inclusive a tentativa de "criar" R$ 1.000.000 com um preparar falso).\n'
      + 'Com o token: 200. GET /bully/lider continua publico porque o app Flutter consulta a lider.', 6000);

    await legendar('PARTES B e C - Do lado do cliente nada muda: o frontend web faz a transferencia como antes...', 3000);
    await pagina.goto(FRONTEND);
    await pagina.selectOption('#agenciaLogin', '0');
    await pagina.fill('#usuario', 'ana');
    await pagina.fill('#senha', 'ana123');
    await pagina.click('#formularioLogin button[type=submit]');
    await expect(pagina.locator('#telaApp')).toBeVisible();
    await legendar('Ana entra pela agencia 0. Vai transferir R$ 50 da conta 0 (agencia 0) para a conta 1 (agencia 1).\n'
      + 'A agencia 0 confere o JWT e ENCAMINHA o pedido a lider (agencia 2), que coordena o 2PC.', 4500);
    await pagina.fill('#transferenciaOrigem', '0');
    await pagina.fill('#transferenciaDestino', '1');
    await pagina.fill('#transferenciaValor', '50');
    await pagina.click('#formularioTransferencia button[type=submit]');
    await expect(pagina.locator('#mensagem')).toContainText('2PC', { timeout: 20_000 });
    await pagina.locator('#mensagem').scrollIntoViewIfNeeded();
    await legendar('Fase 1: a lider pergunta "voce consegue?" as agencias 0 (DEBITO, reserva o valor) e 1 (CREDITO).\n'
      + 'As duas votam SIM e gravam a promessa em disco. Fase 2: a lider grava COMMIT e avisa as duas.', 6500);
    await pagina.fill('#transferenciaOrigem', '0');
    await pagina.fill('#transferenciaDestino', '99');
    await pagina.fill('#transferenciaValor', '10');
    await pagina.click('#formularioTransferencia button[type=submit]');
    await expect(pagina.locator('#mensagem')).toContainText('abortada', { timeout: 20_000 });
    await pagina.locator('#mensagem').scrollIntoViewIfNeeded();
    await legendar('Agora para a conta 99, que NAO existe: a agencia 0 vota NAO -> ABORT (HTTP 422).\n'
      + 'No Sprint 2 era exatamente aqui que o dinheiro sumia (debitava e a mensagem de credito morria).', 6500);

    await pagina.goto(PAINEL);
    await atualizarPainel();
    await legendar('De volta ao painel: a agencia 2 registra as coordenacoes (CONCLUIDA/COMMIT e CONCLUIDA/ABORT);\n'
      + 'as agencias 0 e 1 registram suas participacoes (COMMITADO / ABORTADO). Nenhuma reserva ficou presa.', 7000);

    await legendar('PARTE D - Cenarios 3 e 5: a COORDENADORA cai depois da votacao e ANTES de decidir.\n'
      + 'Injetamos a falha na agencia 2 e desligamos o reinicio automatico para ela NAO voltar sozinha.', 5000);
    await recriarAgencia2('coordenador-antes-de-decidir');
    await comando('docker update --restart=no iceibank-agencia-2-1', 'docker update --restart=no iceibank-agencia-2-1', {}, 2);
    const bloqueada = await transferirPelaApi(0, 1, 100);
    await mostrarHttp('Invoke-RestMethod -Method Post http://localhost:4000/transferencias -Body \'{"idOrigem":0,"idDestino":1,"valor":100}\'', bloqueada);
    await esperarMs(5000);
    await legendar('A lider caiu (agencia 2 FORA DO AR). As agencias 0 e 1 ja tinham votado SIM: estao "em duvida".\n'
      + 'A conta 0 tem R$ 100 RESERVADOS e elas NAO podem decidir sozinhas: perguntam a coordenadora, que nao responde.', 8000);
    const contaAgora = await http('GET', `${url(0)}/contas/0`, { cabecalhos: { Authorization: `Bearer ${jwt}` } });
    const tudo = contaAgora.json.saldo;
    const saqueTudo = await http('POST', `${url(0)}/contas/0/sacar`, { corpo: { valor: tudo }, cabecalhos: { Authorization: `Bearer ${jwt}` } });
    await mostrarHttp(`Invoke-RestMethod -Method Post http://localhost:4000/contas/0/sacar -Body '{"valor":${tudo}}'   # sacar tudo`, saqueTudo);
    await legendar('Este e o BLOQUEIO do 2PC: o dinheiro reservado nao pode ser usado (saque recusado com 422)\n'
      + 'enquanto a coordenadora estiver fora. E uma falha de liveness, nao de safety: a soma nunca mudou.', 8000);
    await comando('docker compose start agencia-2', 'docker compose start agencia-2', {}, 2);
    await legendar('A coordenadora volta: recuperar() encontra a transacao sem decisao gravada e presume ABORT;\n'
      + 'os participantes perguntam de novo, recebem ABORT e liberam a reserva.', 3000);
    await esperar(semDuvida, 'participantes resolverem a duvida', 90_000);
    await esperarMs(2000);
    await terminal([{ texto: "PS> docker compose logs agencia-0 agencia-1 agencia-2 | Select-String 'ABORTO_PRESUMIDO|RESOLVIDA_POR_CONSULTA'", tipo: 'cmd' }]);
    const logs = (await rodar('docker compose logs --no-color agencia-0 agencia-1 agencia-2')).linhas
      .filter((l) => /ABORTO_PRESUMIDO|RESOLVIDA_POR_CONSULTA/.test(l)).slice(-3)
      .map((l) => ({ texto: l.replace(/\s+INFO\s+RegistroEventos\s+:\s*/, ' ').replace(/txId=([0-9a-f]{8})[0-9a-f-]{28}/, 'txId=$1').slice(0, 170), tipo: 'nota' }));
    await terminal(logs);
    await legendar('Bloqueio encerrado: nenhuma reserva presa, soma dos saldos igual a de antes.', 5000);
    await recriarAgencia2(null);

    await legendar('PARTE D - Cenario 4: a coordenadora cai DEPOIS de gravar COMMIT e antes de avisar os participantes.\n'
      + 'Desta vez o Docker a reinicia sozinho (restart: on-failure).', 5000);
    await recriarAgencia2('coordenador-apos-decidir');
    const c4 = await transferirPelaApi(0, 1, 40);
    await mostrarHttp('Invoke-RestMethod -Method Post http://localhost:4000/transferencias -Body \'{"idOrigem":0,"idDestino":1,"valor":40}\'', c4);
    await legendar('O cliente recebeu ERRO (503)... mas a decisao COMMIT ja estava gravada no disco da coordenadora.', 4000);
    await esperar(semDuvida, 'commit ser entregue', 90_000);
    await esperarMs(2000);
    await legendar('A coordenadora voltou e entregou o COMMIT: a transferencia aconteceu mesmo com o erro no cliente.\n'
      + 'Por isso a decisao e gravada ANTES de ser comunicada (e por isso o comprovante consultavel da Parte F).', 7000);
    await recriarAgencia2(null);

    await legendar('PARTE E - Observabilidade: transacoes.mjs consulta as 3 agencias e mostra cada transacao e seu estado.', 2500);
    const saida = await rodar('node agencia/transacoes.mjs', { TOKEN_INTERNO: TOKEN });
    await terminal([{ texto: 'PS> node agencia\\transacoes.mjs', tipo: 'cmd' }, ...saida.linhas.filter((l) => /===|coordenador\]|\[conta\]/.test(l)).slice(0, 14).map((t) => ({ texto: t }))]);
    await legendar('Coordenadora: estado + decisao + voto de cada participante. Participantes: DEBITO/CREDITO e estado.', 6000);

    await legendar('PARTE F - A decisao e publicada no SNS -> fila SQS -> Lambda gerar-comprovante -> S3 + DynamoDB.\n'
      + 'Uma segunda Lambda, consultar-comprovante, responde GET /comprovantes/{txId} pelo API Gateway.', 5000);
    const f = await transferirPelaApi(0, 1, 25);
    await mostrarHttp('Invoke-RestMethod -Method Post http://localhost:4000/transferencias -Body \'{"idOrigem":0,"idDestino":1,"valor":25}\'', f);
    await mostrarComprovante(f.json.txId);
    await comando('docker compose exec localstack awslocal s3 ls s3://iceibank-comprovantes/comprovantes/',
      'docker compose exec -T localstack awslocal s3 ls s3://iceibank-comprovantes/comprovantes/', {}, 4);
    await legendar('O comprovante chegou ao S3 e ao DynamoDB poucos segundos depois, e a API o devolve pelo txId.\n'
      + 'A Lambda e idempotente (attribute_not_exists(txId)) porque a fila entrega "pelo menos uma vez".', 7000);

    await legendar('PARTE F - A nuvem NAO esta no caminho critico: paramos o LocalStack e transferimos de novo.', 3000);
    await comando('docker compose stop localstack', 'docker compose stop localstack', {}, 2);
    const semNuvem = await transferirPelaApi(0, 1, 15);
    await mostrarHttp('Invoke-RestMethod -Method Post http://localhost:4000/transferencias -Body \'{"idOrigem":0,"idDestino":1,"valor":15}\'', semNuvem);
    await esperarMs(4000);
    const falhou = (await rodar('docker compose logs --no-color agencia-2')).linhas.filter((l) => /NUVEM_PUBLICACAO_FALHOU/.test(l)).slice(-1)
      .map((l) => ({ texto: l.replace(/\s+INFO\s+RegistroEventos\s+:\s*/, ' ').replace(/txId=([0-9a-f]{8})[0-9a-f-]{28}/, 'txId=$1').slice(0, 170), tipo: 'erro' }));
    await terminal([{ texto: "PS> docker compose logs agencia-2 | Select-String 'NUVEM_'", tipo: 'cmd' }, ...falhou]);
    await legendar('COMMIT normal (HTTP 200) com a nuvem fora do ar: so o comprovante deixou de ser publicado\n'
      + '(NUVEM_PUBLICACAO_FALHOU). A publicacao e "melhor esforco", com timeout curto, fora do 2PC.', 7000);
    await comando('docker compose --profile nuvem start localstack', 'docker compose --profile nuvem start localstack', {}, 2);
    await esperar(async () => (await http('GET', 'http://localhost:4566/_localstack/health', { timeout: 2000 })).status === 200, 'LocalStack voltar', 180_000);
    await legendar('O LocalStack voltou vazio (ele nao guarda estado): recriamos os recursos com o init.sh...', 1000);
    const init = await comando('docker compose exec localstack sh /scripts/init.sh', 'docker compose exec -T localstack sh /scripts/init.sh', {}, 0);
    await terminal(init.linhas.filter((l) => /^(Criando|Ligando|Expondo|Pronto)/.test(l)).map((t) => ({ texto: t })));
    await contarComprovantes();
    const perdido = await http('GET', `${API_COMPROVANTES}/${semNuvem.json.txId}`, { timeout: 10_000 });
    await mostrarHttp(`Invoke-RestMethod ${API_COMPROVANTES.replace('http://localhost:4566', '')}/${curtoTx(semNuvem.json.txId)}...`, perdido);
    await pagina.evaluate((t) => window.__comprovante(t),
      `GET /comprovantes/${curtoTx(semNuvem.json.txId)}...  ->  HTTP ${perdido.status}\n\n${JSON.stringify(perdido.json, null, 2)}\n\n(transferencia feita com o LocalStack parado)`);
    await legendar('O comprovante daquela transferencia NUNCA sera gerado: o evento nao foi publicado e a recuperacao\n'
      + 'do 2PC nao republica. A correcao seria o padrao outbox (discutido no RESPOSTAS.md).', 7000);

    await legendar('Resumo do Sprint 4: 2PC com reserva, voto e decisao duraveis, idempotencia, aborto presumido e reentrega;\n'
      + '3 agencias em containers com volumes; rotas internas com token; comprovantes serverless no LocalStack.\n'
      + 'Testes: 83 Java (14 so do 2PC com os 5 cenarios de falha), 10 Dart e a regressao do Sprint 3 no Playwright.', 9000);
  } finally {
    clearInterval(relogio);
    await esperarMs(1200);
    const video = pagina.video();
    await contexto.close();
    if (video) await video.saveAs(path.join(PASTA_VIDEOS, 'sprint4-apresentacao.webm'));
  }
});
