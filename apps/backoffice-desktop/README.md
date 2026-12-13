# backoffice-desktop

Aplicação desktop (JavaFX + JPA/Hibernate) do analista de risco. Cadastra clientes, contas, dispositivos e transações no **PostgreSQL**, trata a fila de transações que pedem revisão e consulta a **risk-api** para investigar a rede de dispositivos compartilhados.

Depois de cada gravação confirmada no banco, o desktop publica um evento no Redis (`spd.pg.events`), e o [integrador](../integrador/README.md) leva a mudança ao Neo4j. O formato dos eventos está em [docs/esquema-eventos.md](../../docs/esquema-eventos.md).

## Telas

A janela principal tem seis abas. Cada uma recarrega os dados quando é aberta.

| Aba | O que faz | Eventos publicados |
|---|---|---|
| Clientes | Cadastra, edita e exclui clientes, com o endereço | `customer.created`, `updated`, `deleted` |
| Contas | Cadastra, edita e exclui contas, sempre ligadas a um cliente | `account.created`, `updated`, `deleted` |
| Dispositivos | Cadastra e edita dispositivos (não há exclusão) | `device.created`, `updated` |
| Transações | Registra transferências; não altera nem exclui. Se a transação usa um dispositivo, cria ou atualiza o vínculo conta-dispositivo | `transaction.created`, `account_device.linked` |
| Fila de revisão | Lista as transações com decisão `REVISAR`; o analista aprova ou bloqueia | `transaction.reviewed` |
| Investigação | Mostra os dispositivos usados por várias contas e desenha o anel do dispositivo selecionado | nenhum (só consulta a API) |

### Fila de revisão

Lista as decisões `REVISAR` da mais antiga para a mais nova, com origem, destino, valor, score e as regras que dispararam. **Aprovar** ou **Bloquear** grava a nova decisão em `risk_decision` e publica `transaction.reviewed`; o integrador atualiza `decision` e `reviewedAt` no nó `Transaction` do Neo4j. Uma transação já revisada não pode ser revisada de novo.

A fila só se enche com decisões que estão no PostgreSQL: as da carga de demonstração ou as que o integrador gravar a partir de `transaction.decided` da API.

### Investigação

Consulta `GET /investigation/shared-devices` e `GET /investigation/shared-devices/{id}/accounts` da risk-api. O dispositivo selecionado aparece no centro (vermelho), as contas que o usam em volta (azul, com número e titular) e outros dispositivos ligados às mesmas contas num círculo externo (laranja). Se a API estiver fora do ar, a tela avisa em vez de travar.

## Como rodar

Pré-requisitos: Java 25 ou superior, Maven e Docker.

1. Copie o `.env` e suba os bancos e o Redis, na raiz do projeto:

   ```bash
   cp .env.example .env
   docker compose up -d
   ```

2. Defina `POSTGRES_PASSWORD` no `.env` (é a única variável obrigatória do desktop).

3. Abra o desktop:

   ```bash
   mvn -pl apps/backoffice-desktop -am javafx:run
   ```

As tabelas são criadas pelo Hibernate na primeira execução (`hbm2ddl.auto=update`), e as cinco regras do catálogo de risco são inseridas em `risk_rule` se ainda não existirem. Para a aba de investigação funcionar, a risk-api precisa estar no ar (`mvn -pl apps/risk-api spring-boot:run`) e o Neo4j precisa ter dados; a carga de demonstração (`mvn -pl apps/integrador exec:java@carga-demo`) cria dispositivos compartilhados e decisões `REVISAR` de exemplo. Para o evento chegar ao Neo4j, o integrador também precisa estar rodando (`mvn -pl apps/integrador exec:java@integrador`).

## Configuração

Cada variável é lida do ambiente do processo e, se não existir, do arquivo `.env` (procurado na pasta atual e nas de cima). Variável em branco é ignorada.

| Variável | Padrão | Uso |
|---|---|---|
| `POSTGRES_PASSWORD` | obrigatória | Senha do PostgreSQL |
| `POSTGRES_HOST` | `localhost` | Servidor do PostgreSQL |
| `POSTGRES_PORT` | `5432` | Porta do PostgreSQL |
| `POSTGRES_DB` | `risco` | Banco |
| `POSTGRES_USER` | `risco` | Usuário |
| `REDIS_URI` | `redis://localhost:6379` | Onde os eventos são publicados |
| `API_URL` | `http://localhost:8080` | Endereço completo da risk-api, usado pela investigação |

## Estrutura

| Pacote | Conteúdo |
|---|---|
| `desktop` | `App`, a aplicação JavaFX |
| `desktop.controlador` | Controladores das telas (MVC). `CrudControlador` é a base das telas de cadastro |
| `desktop.modelo` | Entidades JPA do modelo relacional ([diagrama](../../docs/diagramas)) |
| `desktop.repositorio` | `RepositorioGenerico` (CRUD que publica eventos), `TransacaoServico`, `RevisaoServico` e a conversão de entidades em eventos (`ConversoresEvento`) |
| `desktop.infra` | Configuração (`ConfiguracaoBanco`, `ConfiguracaoRedis`, `ConfiguracaoApi`), fábrica JPA, catálogo de regras de risco (`CatalogoRegras`) e `PublicadorEventosRedis` |
| `desktop.investigacao` | Cliente HTTP da API (`ClienteInvestigacao`) e o cálculo do desenho da rede (`LayoutRede`) |
| `resources/fxml` | Uma tela FXML por aba, mais `principal.fxml` com o `TabPane` |

### Como um evento sai do desktop

1. A tela chama o repositório (ou um serviço) dentro de uma transação JPA.
2. Depois do commit, o `ConversorEvento` da entidade monta o `EventoCrud` (tipo do evento, `pgId` e campos).
3. O `PublicadorEventosRedis` o converte no envelope `CrudOperation` do módulo [common](../../libs/common/README.md) e o publica em `spd.pg.events`, sem bloquear a tela.

Operação sem evento previsto no esquema (por exemplo, excluir uma transação) lança `UnsupportedOperationException` e nada é gravado.

## Testes

```bash
mvn -pl apps/backoffice-desktop -am test
```

Os testes usam H2 em memória, um servidor HTTP falso para a API e, para o esquema, PostgreSQL em container (Testcontainers, só precisa do Docker). Os testes que abrem telas JavaFX são pulados quando não há ambiente gráfico.

## JavaDoc

```bash
mvn -pl apps/backoffice-desktop javadoc:javadoc
```

A documentação é gerada em `apps/backoffice-desktop/target/reports/apidocs`.

## Limitações

- **Redis fora do ar perde eventos.** O Pub/Sub não guarda mensagens e o desktop só registra a falha em log. A gravação no PostgreSQL continua valendo, mas o Neo4j não recebe a mudança. Ver [Garantias e limitações](../../docs/esquema-eventos.md#garantias-e-limitações).
- **A decisão do analista pode ser sobrescrita.** Se a API avaliar de novo a mesma transação, o `transaction.decided` mais recente substitui a decisão gravada na fila de revisão.
- **Sem autenticação.** O desktop assume um único analista com acesso direto ao banco.
- **Consultas na thread da tela.** Os cadastros e a fila consultam o banco na thread da interface, o que basta para o volume de demonstração. Só a investigação roda fora dela.
