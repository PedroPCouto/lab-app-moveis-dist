import { readFileSync, existsSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const raiz = join(dirname(fileURLToPath(import.meta.url)), '..');

function doArquivoEnv(chave) {
  const arquivo = join(raiz, '.env');
  if (!existsSync(arquivo)) return undefined;
  const linha = readFileSync(arquivo, 'utf-8').split(/\r?\n/).find((l) => l.startsWith(`${chave}=`));
  return linha ? linha.slice(chave.length + 1).trim() : undefined;
}

const token = process.env.TOKEN_INTERNO || doArquivoEnv('TOKEN_INTERNO') || 'troque-este-segredo';
const offset = parseInt(process.env.OFFSET || '0', 10);
const hosts = (process.env.AGENCIAS_HOSTS || 'localhost,localhost,localhost').split(',');
const agencias = [0, 1, 2].map((id) => ({
  id,
  url: process.env[`AGENCIA_URL_${id}`] || `http://${hosts[id]}:${4000 + offset + id}`,
}));

const curto = (txId) => txId.slice(0, 8);
const reais = (v) => Number(v).toFixed(2);

console.log(`Estado das transacoes 2PC em ${new Date().toLocaleString('pt-BR')}`);
for (const agencia of agencias) {
  console.log(`\n=== Agencia ${agencia.id} (${agencia.url}) ===`);
  try {
    const resp = await fetch(`${agencia.url}/2pc/transacoes`, {
      headers: { 'x-token-interno': token },
      signal: AbortSignal.timeout(2000),
    });
    if (!resp.ok) {
      console.log(`  resposta ${resp.status} (token interno correto?)`);
      continue;
    }
    const { lider, coordenacoes, participacoes, contas, vetor } = await resp.json();
    console.log(`  lider conhecida: ${lider ?? 'nenhuma'}   vetor: [${vetor.join(',')}]`);
    for (const c of coordenacoes) {
      const votos = c.participantes.map((p) => `${p.operacao.tipo}@${p.agencia}=${p.voto ?? '?'}${p.confirmou ? '' : '(sem confirmacao)'}`);
      console.log(`  [coordenador] ${curto(c.txId)}  estado=${c.estado}  decisao=${c.decisao ?? '-'}  ${c.idOrigem}->${c.idDestino} R$ ${reais(c.valor)}  ${votos.join(' ')}`);
    }
    for (const p of participacoes) {
      console.log(`  [participante] ${curto(p.txId)}  ${p.operacao.tipo} conta ${p.operacao.idConta} R$ ${reais(p.operacao.valor)}  estado=${p.estado}  coordenador=${p.coordenador}${p.motivo ? `  motivo=${p.motivo}` : ''}`);
    }
    if (coordenacoes.length + participacoes.length === 0) console.log('  (nenhuma transacao)');
    for (const c of contas) {
      const reservado = Number(c.reservado) > 0 ? `  RESERVADO R$ ${reais(c.reservado)}` : '';
      console.log(`  [conta] ${c.id}  saldo R$ ${reais(c.saldo)}${reservado}`);
    }
  } catch (erro) {
    console.log('  fora do ar');
  }
}
