# Latência da avaliação de risco

Medição da latência de `POST /transactions/evaluate` com o simulador de transações. A meta é que a avaliação deve terminar dentro do tempo limite do `risk-engine` (300 ms, [regras-risco.md](regras-risco.md), seção 4) e toda requisição deve receber uma decisão.

## 1. O que é medido

A avaliação tem três partes no servidor, e o tempo limite vale só para a primeira:

| Parte | Onde | Limitada pelos 300 ms? |
|---|---|---|
| Motor de regras | `MotorRisco.avaliar`: as 5 regras rodam em paralelo, cada uma em uma thread virtual, e a que não termina em 300 ms conta como incompleta (`TEMPO_ESGOTADO`) | Sim |
| Gravação da decisão | `TransacaoRepositorio.gravarDecisao`: `SET` de `score` e `decision` no nó `Transaction` | Não |
| HTTP | Spring MVC, validação, JSON e rede | Não |

Por isso o simulador mede três tempos para cada requisição:

- **Latência** (vista pelo cliente): do instante em que a requisição *deveria* sair até a resposta. É o número usado nos percentis.
- **Motor** e **gravação** (vistos pelo servidor): lidos do cabeçalho `Server-Timing` que a API devolve (`motor;dur=12.345, gravacao;dur=3.210`, em milissegundos).
- **Tempo esgotado**: fração das respostas com `completa=false`, ou seja, em que alguma regra não terminou a tempo e a decisão virou no mínimo `REVISAR`.

A meta é atendida quando o **p95 do motor** fica abaixo de 300 ms e toda resposta traz uma decisão. A latência do cliente mostra o custo total para quem chama a API.

## 2. Método

**Massa.** O simulador carrega no Neo4j uma massa gerada pelo [gerador de massa](gerador-de-massa.md), maior que a de demonstração e com prefixo próprio (`sim-`, `SIM-`), para não se misturar com ela. Com `contas=10000` (padrão) são cerca de 10.000 contas, 10.000 dispositivos e 19.000 transferências nos últimos 9 dias (o gerador limita cada conta normal a 3 origens, o que dá ~1,9 transferência por conta), mais os cenários de fraude (dispositivo compartilhado, ciclos de 3 e de 5 contas e conta-laranja). A carga é refeita a cada execução, porque as janelas das regras são relativas a "agora".

**Transações.** Cada requisição avalia uma transação nova, sorteada pelo mix (padrão em parênteses):

| Perfil | O que exercita |
|---|---|
| `normal` (70%) | Contas normais, valor baixo, dispositivo da própria conta: nenhuma regra deve disparar |
| `valor_alto` (10%) | `VALOR_ALTO` (acima de R$ 5.000,00) |
| `ciclo` (10%) | `CICLO`: transferência entre contas consecutivas de um anel, fechando um caminho de volta |
| `dispositivo_compartilhado` (5%) | `DISPOSITIVO_COMPARTILHADO`: origem e dispositivo do grupo de 4 contas |
| `dispositivo_novo` (5%) | `DISPOSITIVO_NOVO`: origem normal com o dispositivo de outra conta |

As transações de cada fase são gravadas no grafo **antes** da fase (`MERGE` de `Transaction`, `SENT` e `RECEIVED_BY`, como o integrador faria), com `simulado = true`. Assim a `VELOCIDADE` vê o histórico real, a gravação da decisão encontra o nó, e a medição inclui só a chamada à API. No fim, as transações simuladas são removidas.

**Fases.**

1. **Aquecimento**: 500 requisições com 4 clientes, descartadas (JIT da JVM, cache de páginas do Neo4j, pool de conexões).
2. **Taxa fixa (laço aberto)**: 10, 50 e 100 req/s por 60 s cada. A requisição `k` é agendada para `início + k / taxa` e sai nesse instante mesmo que as anteriores ainda não tenham respondido. A latência é contada a partir do instante agendado, então um atraso do servidor que atrase o envio também entra na medida (evita a "omissão coordenada", em que um servidor lento faz o cliente enviar menos e os percentis parecem melhores).
3. **Concorrência fixa (laço fechado)**: 1, 10 e 50 clientes, 2.000 requisições por nível. Cada cliente só envia a próxima depois da resposta da anterior: mostra o throughput máximo e como a latência cresce na saturação.

**Percentis** pelo método do posto mais próximo, sem interpolação (o p95 é sempre uma das amostras). Só entram requisições com HTTP 200; os erros são contados à parte.

## 3. Como rodar

Pré-requisitos: Docker, o `.env` na raiz (de `.env.example`) e a risk-api apontando para o mesmo Neo4j.

```bash
docker compose up -d neo4j
mvn -pl apps/risk-api spring-boot:run
```

Em outro terminal:

```bash
mvn -pl apps/integrador -am install -DskipTests
```

```bash
mvn -pl apps/integrador exec:java@simulador
```

Parâmetros (`-Dexec.args="chave=valor ..."`), com os padrões:

| Parâmetro | Padrão | Descrição |
|---|---|---|
| `api` | `API_URL` do `.env`, ou `http://localhost:<API_PORT ou 8080>` | URL base da risk-api |
| `contas` | `10000` | Contas normais da massa |
| `semente` | `42` | Semente da massa e das transações |
| `carregar` | `true` | Recarregar a massa antes de medir |
| `mix` | `normal=70,valor_alto=10,ciclo=10,dispositivo_compartilhado=5,dispositivo_novo=5` | Proporção dos perfis |
| `aquecimento` | `500` | Requisições de aquecimento |
| `taxas` | `10,50,100` | Fases em laço aberto (req/s); `-` para pular |
| `duracao` | `60` | Segundos de cada fase em laço aberto |
| `clientes` | `1,10,50` | Fases em laço fechado; `-` para pular |
| `requisicoesConcorrencia` | `2000` | Requisições de cada fase em laço fechado |
| `limiteMs` | `300` | Tempo limite usado na comparação (deve ser o `risco.tempo-limite-ms` da API) |
| `saida` | `target/simulador` | Pasta do `resumo.md` e do `amostras.csv` |
| `manter` | `false` | Manter as transações simuladas no grafo |

Exemplo de rodada curta, para conferir a montagem:

```bash
mvn -pl apps/integrador exec:java@simulador -Dexec.args="contas=1000 taxas=20 duracao=10 clientes=4 requisicoesConcorrencia=200"
```

O simulador imprime um resumo por fase e grava `resumo.md` (as tabelas abaixo) e `amostras.csv` (uma linha por requisição: fase, perfil, latência, motor, gravação, status, decisão e regras).

## 4. Limitações

- **Uma máquina.** Simulador, API e Neo4j rodam na mesma máquina e disputam CPU; em produção o cliente e o banco estariam em outras máquinas. Os números valem para comparar fases entre si, não como capacidade absoluta.
- **Grafo esparso.** A massa tem ~1,9 transferência por conta e poucos anéis de fraude. A busca de ciclo (`CICLO`) custa mais em grafos densos; aumentar `contas` aumenta o grafo, mas não a densidade.
- **Regras atrasadas continuam rodando.** O tempo limite não interrompe a regra atrasada: a tarefa segue no executor e o resultado é descartado ([regras-risco.md](regras-risco.md)). Sob carga alta, essas tarefas ainda ocupam CPU e conexões com o Neo4j e podem atrasar as avaliações seguintes.
- **Só o Neo4j.** O simulador não passa pelo integrador nem pelo PostgreSQL: mede a avaliação, não a sincronização da decisão.
- **Transações gravadas direto no grafo.** A API não tem `POST /transactions`, então o simulador cria as transações direto no Neo4j.
