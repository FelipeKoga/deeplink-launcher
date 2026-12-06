# Modularização ideal para Reflex em escala: taxonomia, regras e dependências cíclicas

Data: 2026-11-07
Pergunta: *"Qual a modularização IDEAL, pensando em apps de grande escala, que permita fazer Reflex? E como fica a dependência cíclica, se o core de uma feature depende do core de outra e essa outra depende da primeira?"*
Premissa: o repo é um laboratório de padrões, então **overkill é aceitável**. O alvo é o desenho que um app com centenas de módulos e vários times adotaria. A seção 9 diz o que custa.

Relação com os outros documentos:
- [2026-11-07-reflex-study.md](2026-11-07-reflex-study.md) §5–6 respondeu "qual o mínimo adequado para *este* app" (`api/impl/ui`). Este documento responde "qual o ideal em escala" e o substitui nesse ponto.
- As fontes verificadas vêm de [2026-09-27-modularization-sources.md](2026-09-27-modularization-sources.md) e são citadas pelos IDs de lá (TAX-xx, DI-xx, NAV-xx, TST-xx, BP-xx, GOV-xx). As duas fontes novas, Square Workflow e Uber RIBs, foram verificadas nesta rodada (§2).

---

## 0. Resposta direta

**1. São três eixos independentes, e cada módulo é uma coordenada neles:**

| Eixo | Pergunta | Valores |
|---|---|---|
| Contrato × implementação | "Quem pode depender disto?" | `api` · `impl` |
| **Headless × UI** (o eixo do Reflex) | "Isto roda sem tela, na JVM?" | `impl` (presenter/VM, sem Compose) · `ui` (renderer) |
| Produção × teste | "Isto entra no binário?" | `impl` · `testing`/`fake` · `robots` |

O api/impl resolve só o primeiro eixo. O Reflex exige o segundo. Escala exige o terceiro.

**2. Taxonomia ideal por feature** (detalhes em §3):

```
:feature:<f>:api       chaves de tela, Outputs, portas que a feature expõe        (todo mundo pode depender)
:feature:<f>:impl      presenters/ViewModels + nó de introspecção + dados privados  (headless, sem Compose)
:feature:<f>:ui        renderers Compose                                          (só o shell de UI depende)
:feature:<f>:testing   fakes da api, para os testes de OUTRAS features             (nunca no runtime)
:feature:<f>:robots    DSL tipada sobre ls/do para testes de comportamento         (nunca no runtime)
```

Além disso: um tier `:domain:*` (regras de negócio compartilhadas, nunca com UI), um tier `:platform:*` (portas de SO com `impl` por plataforma mais `fake`), `:flow:*` (containers que compõem várias features) e **shells**. Os shells são os únicos que dependem de `impl`: `:app:core` (grafo headless), `:app:android|ios|desktop` (+ `ui`) e `:app:cli` (+ `fake`).

**3. Dependência cíclica: o Gradle não deixa existir, então a pergunta certa é "onde cortar".** Há uma regra principal e cinco receitas, uma por causa de ciclo (§5):

- **Regra principal: `impl` nunca depende de `impl`** (App Platform TAX-02, Square TAX-08/DI-35, Airbnb TAX-15, Grab TAX-18). Se o core de A precisa do core de B e vice-versa, cada um depende **da `api` do outro**:
  ```
  feature:a:impl ──▶ feature:b:api
  feature:b:impl ──▶ feature:a:api        ← não há ciclo: api não depende de impl
  ```
  O "ciclo" só existe em runtime, dentro do grafo de DI. Ali ele é legal (A usa um serviço de B, B usa um serviço de A), desde que não seja um ciclo de construção. O Metro detecta ciclos em compilação, e a solução é `Lazy`/`Provider` ou redesenho.
- **Se o ciclo aparece entre as `api`s** (A:api cita um tipo de B:api e vice-versa), a causa decide a solução:

| Causa | Sintoma | Corte |
|---|---|---|
| Modelo compartilhado | os dois falam da mesma entidade | extrair o modelo para `:domain:<x>:api` (shared kernel). A e B dependem *para baixo* |
| Navegação A ⇄ B | A abre B e B abre A | chave de tela em cada `api`, e chaves só carregam **IDs**, nunca tipos da outra feature |
| Resultado de volta | B devolve algo para A | B declara o `Output` na própria `api`. A depende de B. **B nunca conhece A** (Workflow outputs, RIBs listener, Circuit NAV-20) |
| Reação a mudanças | B precisa saber quando A muda algo | A expõe um stream na `api` dela, ou ambos observam o `:domain`. Nunca nos dois sentidos |
| Acoplamento genuíno | não há como cortar sem mentir | **é um contexto só: fundir** (App Platform TAX-03, Slack TAX-14/BP-08) |

- **No Reflex há um caso a mais: a árvore de foco.** Quem cria o nó filho é sempre o **container pai** (Tab, Stack, Sheet, Flow), e ele conhece o filho só pela chave de tela da `api` do filho mais uma fábrica contribuída por DI. O filho não conhece o pai e sobe informação só por `Output`. O artigo diz a mesma coisa pelo outro lado: *"containers lend actions downward; ViewModels never propagate"*. Com isso, **a árvore de foco é acíclica por construção**: dependência pai → api do filho, dados filho → pai via Output.

---

## 1. O que muda quando o app é grande

| Pressão de escala | Consequência para a modularização | Fonte |
|---|---|---|
| Milhares de módulos, configuração do Gradle cara | cada par api/impl dobra a configuração. Criar `api` só quando há inversão real | BP-08, TAX-03, TAX-13 |
| Muitos times | dono por módulo. Feature não depende de feature, só de "interface de feature" | TAX-15, TAX-16 |
| Build local lento | dev apps por feature (Airbnb: >50% dos builds locais) | TAX-15 |
| Grafo frágil | regras **executáveis** por tipo de módulo, não markdown | TAX-04, TAX-27, GOV-03 |
| DI central vira gargalo | contribuição por anotação, grafo só no shell (Metro) | TAX-06, TAX-28, DI-19 |
| Testes de UI caros e instáveis | lógica testada sem device, renderer testado à parte | TST-03, TST-21, artigo Reflex |

O Reflex soma uma pressão que essas fontes não tinham: **um agente precisa rodar o app inteiro sem tela, em milissegundos**. Isso transforma "presenter sem UI" de boa prática em requisito de build.

---

## 2. Como os grandes fazem e o que convergem

| Quem | Separação de lógica × UI | Regra de módulo | Fonte |
|---|---|---|---|
| **Shopify (Reflex)** | Core (VMs, serviços, navegação) × Mobile (views) × CLI | um core por plataforma; "Core knows nothing about Mobile" | artigo, 2026-11-05 |
| **App Platform** (ex-Amazon, KMP) | **Presenter** (Molecule) × **Renderer** (Compose) | `:public`, `:impl`, `:internal`, `:testing`, `:*-robots`, `:app`. **Só `:app` depende de `:impl`**. Checker no Gradle | TAX-01, TAX-02, TAX-04, TST-01..03, NAV-26 |
| **Square** | (Workflow, abaixo) | `:public` / `:impl-real` / `:impl-fake`. Proíbe impl→impl. 7.000+ módulos, 300+ dev apps | TAX-07, TAX-08, DI-35 |
| **Square Workflow** | Workflows produzem **renderings** (view models com callbacks), e a UI só faz o bind. *"Navigation is just another form of presenter state"*. Árvore de workflows ("workflows of workflows"), e o filho sobe dados por **outputs** | — | square.github.io/workflow (verificado em 2026-11-07) |
| **Uber RIBs** | Interactor (lógica) × View opcional. *"The app's business logic structure should not need to strictly mirror the structure of the UI."* O filho fala com o pai por uma **listener interface** que o pai implementa e coloca no grafo de DI | árvore de RIBs. O Builder é o único que conhece DI | github.com/uber/RIBs/wiki (verificado em 2026-11-07) |
| **Slack (Circuit)** | `Presenter` × `Ui` por `Screen` key. Resultado volta só para quem pediu | api/impl **só para desfazer ciclos** | TAX-14, BP-08, NAV-20, NAV-21 |
| **Airbnb iOS** | — | 12 tipos de módulo. Feature não depende de feature, só de "feature interface" irmã | TAX-15 |
| **Afterpay** | — | `:api`, `:impl`, `:wiring`, `:fakes`, `:demo`. Dependências só para os lados ou de cima para baixo | TAX-16 |
| **Google (NiA + Nav3)** | — | chave de navegação na `api`, conteúdo na `impl`, entradas por multibinding | TAX-09, TAX-11 |

**Convergência:** sem exceção, quem é grande e quer testar lógica rápido já separa **presenter sem UI** de **renderer**. Isso vale para App Platform, Workflow, RIBs, Circuit e Reflex. O que o Reflex acrescenta é **padronizar o presenter a ponto de uma máquina operá-lo** (estado em JSON, actions com schema, árvore de foco). A modularização ideal é a de App Platform/Square com o eixo headless explícito no nome do módulo.

---

## 3. Taxonomia ideal

### 3.1 Tipos de módulo

| Tipo | Path | Contém | Compose? | Runtime? |
|---|---|---|---|---|
| **feature api** | `:feature:<f>:api` | `ScreenKey`s (`@Serializable`), `Output`s, interfaces que a feature oferece a outras (ex.: `FolderPicker`) | ❌ | ✅ |
| **feature impl** | `:feature:<f>:impl` | presenters/ViewModels (`ReflexViewModel`), State/Action/Message, nó de introspecção, dados **privados** da feature, contribuições de DI | ❌ (checado) | ✅ |
| **feature ui** | `:feature:<f>:ui` | renderers Compose, previews, registro `ScreenKey → renderer` | ✅ | ✅ (só shells de UI) |
| **feature testing** | `:feature:<f>:testing` | fakes das interfaces da `api` (para testes de *outras* features) | ❌ | ❌ |
| **feature robots** | `:feature:<f>:robots` | DSL tipada sobre `ls`/`do` (`HomeRobot.type(link)`, `.launch()`, `.expectDetails()`) | ❌ | ❌ |
| **domain** | `:domain:<d>:{api, impl, testing}` | entidades, repositórios, use cases e invariantes compartilhados. **Nunca tem `ui`** | ❌ | ✅ / ❌ |
| **platform** | `:platform:<p>:{api, impl, fake}` | portas de SO (abrir URL, clipboard, arquivos, share, atalhos). `impl` com `androidMain`/`iosMain`/`jvmMain` finos, `fake` fail-by-default | ❌ | `impl` ✅, `fake` só no CLI |
| **library** | `:library:<vendor>:{api, impl, fake}` | integrações de vendor (RevenueCat, Firebase, adb/xcrun) | ❌ | idem |
| **flow** | `:flow:<name>` | containers/presenters que compõem várias features (onboarding, checkout). Só dependem de `feature:*:api` | ❌ | ✅ |
| **foundation** | `:foundation:<x>` | runtime Reflex (`ReflexViewModel`, `IntrospectionNode`, containers, Navigator), coroutines, serialization | ❌ | ✅ |
| **foundation ui** | `:foundation:designsystem`, `:foundation:ui` | tema, componentes visuais | ✅ | ✅ (só shells de UI) |
| **app core** | `:app:<variant>:core` | grafo de DI headless (`@DependencyGraph` do Metro), raiz da árvore de foco, lista de containers | ❌ | ✅ |
| **app shell** | `:app:<variant>:{android, ios, desktop}` | `Activity`/`UIViewController`/`main`, junta `core` + todos os `ui` + `platform:*:impl` | ✅ | — |
| **app cli** | `:app:<variant>:cli` | `main` JVM, NDJSON stdin/stdout, guard. Junta `core` + `platform:*:fake` + `library:*:fake` | ❌ (checado) | — |
| **dev cli** | `:dev:<f>-cli` | CLI de **uma** feature: o `impl` dela + `testing` das features vizinhas + fakes | ❌ | — |

Notas de desenho:
- **`impl` é headless por definição.** O nome continua `impl` porque, no eixo contrato × implementação, é exatamente isso. A diferença é que, numa feature com tela, a parte com Compose foi extraída para `ui`. Com isso, "o que o agente opera" e "a implementação da feature" coincidem.
- **`ui` depende de `impl`, e não só de `api`.** O renderer precisa conhecer o `State` e o `Action` da tela, que são o contrato tela ↔ presenter, não o contrato feature ↔ feature. Por isso State/Action ficam `public` no `impl`. Serviços e repositórios privados continuam `internal`. Alternativa mais estrita (App Platform usa algo parecido, com `:internal`): mover State/Action para `:feature:<f>:model`. Só vale com times diferentes para presenter e renderer.
- **`robots` é o "SDK de teste" do artigo, por feature.** A Shopify tem um SDK único em Bun. Em escala, cada time publica os robots das suas telas e as jornadas cross-feature os compõem. App Platform já tem `:*-robots` para UI tests (TST-01, TST-02). Aqui eles falam o protocolo Reflex.
- **`dev cli`** é o equivalente headless dos dev apps da Airbnb/Square (TAX-15, TAX-08). Compila uma feature, sobe em ~300 ms e permite ao agente iterar sem compilar o app inteiro.

### 3.2 Matriz de dependências permitidas

Linhas dependem de colunas. ✅ permitido · ⛔ proibido · — não se aplica.

| de \ para | f:api | f:impl | f:ui | f:testing | f:robots | domain:api | domain:impl | platform:api | platform:impl/fake | flow | foundation | foundation-ui |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| **f:api** | ✅ (outras, sem ciclo) | ⛔ | ⛔ | ⛔ | ⛔ | ✅ | ⛔ | ⛔ | ⛔ | ⛔ | ✅ | ⛔ |
| **f:impl** | ✅ | ⛔ (só o próprio `api`) | ⛔ | ⛔ | ⛔ | ✅ | ⛔ | ✅ | ⛔ | ⛔ | ✅ | ⛔ |
| **f:ui** | ✅ | ✅ **só o próprio** | ⛔ | ⛔ | ⛔ | ✅ (modelos) | ⛔ | ⛔ | ⛔ | ⛔ | ✅ | ✅ |
| **f:testing** | ✅ (o próprio) | ⛔ | ⛔ | ⛔ | ⛔ | ✅ | ⛔ | ✅ | ⛔ | ⛔ | ✅ | ⛔ |
| **f:robots** | ✅ | ⛔ | ⛔ | ⛔ | ✅ (outros) | ✅ | ⛔ | ⛔ | ⛔ | ⛔ | ✅ (reflex-testing) | ⛔ |
| **domain:impl** | ⛔ | ⛔ | ⛔ | ⛔ | ⛔ | ✅ | ⛔ (outro domain:impl) | ✅ | ⛔ | ⛔ | ✅ | ⛔ |
| **platform:impl** | ⛔ | ⛔ | ⛔ | ⛔ | ⛔ | ⛔ | ⛔ | ✅ (o próprio) | ⛔ | ⛔ | ✅ | ⛔ |
| **flow** | ✅ | ⛔ | ⛔ | ⛔ | ⛔ | ✅ | ⛔ | ⛔ | ⛔ | ⛔ | ✅ | ⛔ |
| **app:core** | ✅ | ✅ | ⛔ | ⛔ | ⛔ | ✅ | ✅ | ✅ | ⛔ | ✅ | ✅ | ⛔ |
| **app:android/ios/desktop** | ✅ | ✅ | ✅ | ⛔ | ⛔ | ✅ | ✅ | ✅ | ✅ (`impl`) | ✅ | ✅ | ✅ |
| **app:cli** | ✅ | ✅ | ⛔ | ✅ | ⛔ | ✅ | ✅ | ✅ | ✅ (`fake`) | ✅ | ✅ | ⛔ |

Invariantes que a matriz garante:
1. **Nenhum módulo do eixo headless alcança Compose.** O classpath de `:app:cli` não tem `org.jetbrains.compose*` nem `androidx.compose*`. Isso é verificado em build (§6).
2. **Só shells dependem de `impl` de terceiros**, o mesmo invariante do App Platform (TAX-02).
3. **`testing`/`fake`/`robots` nunca entram em binário de produção** (TAX-02, TST-01).
4. **Toda aresta entre features passa por uma `api`.** É isso que torna os ciclos impossíveis entre `impl`s (§5).

### 3.3 Onde ficam os dados de uma feature

Uma pergunta recorrente em escala: o repositório fica na feature ou no domain? A regra que já foi decidida em `2026-09-27-capability-vs-feature.md §8` serve aqui sem mudança:
- **Dados usados por uma feature só** ficam no `impl` dela (`internal`).
- **Dados usados por duas ou mais features**, ou com invariantes próprios (o `deeplink`/`folder` deste app), vão para `:domain:<d>`.

O domain nunca tem UI, então é headless de graça. Na prática é ele que **mais elimina ciclos**: a maioria dos "A precisa de B e B precisa de A" é "A e B precisam do mesmo dado" (§5.3a).

---

## 4. A árvore de foco do Reflex e a modularização

O artigo descreve o app como uma árvore: **app → navegadores (Tab, Push, Modal) → rotas → ViewModels**. O CLI foca a folha mais profunda. Em escala, essa árvore atravessa módulos de times diferentes, e por isso precisa de uma regra de propriedade:

```
:app:core                    Root container (Stack)  ── conhece só ScreenKeys (via DI multibinding)
   │                           │
   │                           ├── :feature:home:impl       HomeVM  ── container Tabs (dono da feature home)
   │                           │        ├── aba History    (nó filho, mesmo módulo)
   │                           │        └── aba Folders    (nó filho, mesmo módulo)
   │                           │
   │                           ├── Sheet ── :feature:deeplink:impl   DeepLinkDetailsVM
   │                           │
   │                           └── :flow:onboarding         container Flow  ── compõe ScreenKeys de várias features
```

Regras:
1. **O pai cria o filho pela chave, nunca pela classe.** O container recebe `Map<KClass<out ScreenKey>, NodeFactory>` por multibinding (o mesmo padrão de Nav3 TAX-11 e Circuit NAV-21), e cada `feature:*:impl` contribui com a fábrica das suas telas. O pai depende no máximo da `api` do filho, para conhecer a chave.
2. **O filho nunca conhece o pai.** Para comunicar algo para cima, o filho declara um `Output` na própria `api` (Workflow "outputs", RIBs "listener interface", Circuit "answering navigator" NAV-20). O container traduz o Output em navegação ou em action própria.
3. **Containers emprestam actions para baixo** (`back`, `selectTab`). O `ls` do filho mostra essas actions, mas elas pertencem ao container, como no artigo.
4. **A navegação é estado do container**, não evento (Workflow: *"navigation is just another form of presenter state"*). Por isso ela aparece no `ls` e é testável.

Consequência: **a árvore de runtime pode ter qualquer forma** (A dentro de B dentro de A), mas **o grafo de módulos continua um DAG**. Quem aninha é sempre o container, pela chave, e a chave mora numa `api`. É o que permite a Shopify ter "push de qualquer tela em qualquer aba" sem ciclo de compilação.

---

## 5. Dependência cíclica em detalhe

### 5.1 O Gradle não deixa existir

Um ciclo entre projetos é erro de configuração no Gradle (*"Circular dependency between the following tasks/projects"*). No Kotlin/Swift sem Gradle (SPM, Bazel), a regra é a mesma: o grafo de compilação precisa ser um DAG. A pergunta nunca é "como permitir o ciclo", e sim **"em qual aresta cortar, e o que entra no lugar dela"**.

Há três níveis de "ciclo", e cada um tem um corte diferente:

| Nível | Exemplo | Permitido? | Corte |
|---|---|---|---|
| **Compilação** (módulo → módulo) | `a:impl → b:impl → a:impl` | ⛔ impossível | regra `impl ⛔ impl` + receitas abaixo |
| **DI** (objeto precisa de objeto) | `AService(b: BService)`, `BService(a: AService)` | ⚠️ só se não for na construção | `Lazy<T>`/`Provider<T>` ou redesenho. O Metro acusa em compilação, e o Koin acusa na validação do grafo (DI-22) |
| **Runtime** (dados ou navegação) | Home abre Details, que abre Home | ✅ normal | containers e Outputs (§4) |

### 5.2 Caso 1: o core de A usa o core de B, e o de B usa o de A

Exemplo realista neste app: o **Home** usa o domínio de deeplinks (listar, favoritar) e abre o **Details**. O **Details**, ao duplicar, quer voltar para o Home na aba "Histórico".

```
❌ (o que a pergunta teme)                   ✅ (o que a regra produz)

home:impl ───▶ deeplink:impl                 home:impl ─────▶ deeplink:api  (DeepLinkDetailsKey)
    ▲               │                             │
    └───────────────┘                             ▼
                                             domain:deeplink:api ◀──── deeplink:impl
                                                                         │
                                                         deeplink:impl ──▶ home:api  (HomeKey(tab))
```

- Cada `impl` depende só de `api`s, e nenhuma `api` depende de `impl`, então **não há caminho de volta**.
- O que o Home precisa do Details é a **chave de tela**. O que o Details precisa do Home também é a chave. Chaves moram nas `api`s.
- Os dados que os dois usam (`DeepLink`, `DeepLinkRepository`) não pertencem a nenhum dos dois: descem para `:domain:deeplink:api`. Hoje esse papel é exercido, por acaso, por `:feature:deeplink:api` (o "deeplink é capability, não feature" do estudo de setembro).

Isso responde à pergunta original: **"o core de A depende do core de B" é proibido como aresta de módulo e substituído por "o core de A depende da api de B"**. Se a api de B não tiver o que A precisa, a solução é acrescentar à api de B uma **interface** que o impl de B implementa (inversão de dependência), não abrir uma aresta para o impl.

### 5.3 Caso 2: as próprias `api`s formam ciclo

`a:api → b:api → a:api` é o ciclo que sobra. Ele sempre indica uma de cinco causas:

**(a) Modelo compartilhado.** `FolderKey(folder: Folder)` em `folders:api` e `DeepLink(folder: Folder)` em `deeplink:api`, enquanto `Folder` cita `DeepLink`.
→ Os dois falam da mesma entidade. **Extrair para `:domain:<x>:api`** (shared kernel), e as duas features dependem para baixo. É a causa mais comum, e é por isso que o tier `domain` existe.

**(b) Navegação de mão dupla.** `HomeKey` carrega um `DeepLink`, e `DeepLinkDetailsKey` carrega um `HomeTab`.
→ **Chaves carregam IDs e tipos primitivos, nunca tipos de outra feature.** `DeepLinkDetailsKey(id: DeepLinkId)` com `@JvmInline value class DeepLinkId(val value: String)` no domain. Isso também é o que o Reflex pede para actions (D-12: actions por ID).
→ Alternativa (Tivi, TAX-25): **um módulo central `:navigation:keys`** com todas as chaves. Ele corta qualquer ciclo de navegação, mas vira hotspot de recompilação e de conflito em escala. Só vale com poucas features.

**(c) Resultado de volta.** O Details precisa devolver "pasta escolhida" para quem o abriu.
→ **O filho declara o resultado na própria `api`** (`sealed interface FolderPickerOutput { data class Picked(val id: FolderId) }`). Quem abre depende do filho, e **o filho nunca conhece quem abre** (Workflow outputs, RIBs listener, Circuit `rememberAnsweringNavigator` NAV-20).

**(d) Reação a mudanças do outro.** O Settings precisa saber quando um deeplink é apagado, e o deeplink precisa da preferência "sugestões ligadas" do Settings.
→ Um dos dois expõe **estado observável** na `api` (`Flow<Preferences>`), ou os dois observam o `:domain`. A seta de dependência vai num sentido só, mesmo que a informação circule. Eventos globais ("data cleared") são um `Flow` num domain, não uma chamada de A para B.

**(e) Acoplamento genuíno.** Depois de (a)–(d) ainda sobra mão dupla.
→ **São um contexto só, então fundir os dois em um módulo.** App Platform só cria `api` quando há inversão de dependência (TAX-03), e a Slack usa pares api/impl justamente para desfazer ciclos, não como regra universal (TAX-14, BP-08). Separar o que muda junto só cria ciclos.

### 5.4 Caso 3: ciclo no grafo de DI

Mesmo com o grafo de módulos limpo, `HomePresenter → DeepLinkLauncher → HistoryRecorder → HomePresenter` pode aparecer em runtime. Receitas:
- **Presenters nunca são dependência de ninguém.** São folhas do grafo de DI, criadas pelo container (§4). Isso elimina a maioria dos casos.
- **Serviço ↔ serviço:** quebrar com `Lazy<T>`/`Provider<T>` quando a dependência é de uso, não de construção, ou extrair a parte comum (geralmente um repositório) para baixo.
- **Detecção:** Metro valida em compilação (TAX-28). O Koin atual só valida com o caminho de verificação ligado e pula `List<T>`/nullable (DI-22). É mais um argumento para o Metro numa base grande.

### 5.5 Anti-padrões que "resolvem" o ciclo escondendo-o

| Anti-padrão | Por que é pior que o ciclo |
|---|---|
| Service locator por string/classe (`koin.get(Class.forName(...))`) | o ciclo continua em runtime e some do compilador. O spike precisou disso para o Details (D-22), como sintoma |
| Módulo `:common` que todos usam e onde tudo cai | vira o ciclo inteiro dentro de um módulo só, além de hotspot de recompilação |
| `impl-wiring` dependendo de dois `impl`s para "ligar" um no outro | é impl→impl com outro nome. Square ainda tem wiring (TAX-08), mas com DI por contribuição (Metro, TAX-06) ele é desnecessário |
| Event bus global tipado por `Any` | dependência implícita nos dois sentidos, invisível no grafo e no `ls` |
| Chave de navegação com o modelo inteiro da outra feature | reintroduz o ciclo pela `api` (§5.3b) |

### 5.6 Como verificar

| O quê | Ferramenta |
|---|---|
| Ciclo de módulos | o próprio Gradle (erro) |
| Arestas proibidas por tipo (impl→impl, ui→impl alheio, api→impl) | checker de tipos de módulo (App Platform TAX-04, `modules-graph-assert` TAX-27) |
| Altura máxima do grafo (evita cadeias `api→api→api…`) | `modules-graph-assert` `maxHeight` (TAX-27) |
| Headless de verdade | teste de build: o classpath de `:app:*:cli` e de `feature:*:impl` não pode ter artefato Compose |
| Ciclo de DI | Metro em compilação |
| Uso não declarado ou sobrando | Dependency Analysis Gradle Plugin (GOV-01; a análise KMP cobre só os targets `jvm` e Android) |

---

## 6. Reflex em escala: testes, build e times

### 6.1 Testes

| Camada | Onde roda | O que compila |
|---|---|---|
| Presenter unitário (`reduce` puro) | `feature:<f>:impl` `jvmTest` | 1 módulo |
| **Behavior da feature** (ls/do) | `feature:<f>:impl` `jvmTest` usando `:feature:<f>:robots`, `:feature:<vizinha>:testing` e fakes de platform | a feature e as `api`s vizinhas. **Nunca o app** |
| **Jornada cross-feature** | `:app:core` `jvmTest`, compondo robots de várias features | o core inteiro, sem UI |
| Renderer | `feature:<f>:ui` (`runComposeUiTest` em Desktop/iOS, TST-03) | 1 módulo de UI |
| Smoke de plataforma | Maestro por shell | o app |

**"Share the test":** o Reflex escreve o teste uma vez para as duas plataformas porque o código é escrito duas vezes. Em KMP o código também é escrito uma vez. O ganho em escala vira **testar cada feature isolada**: um time roda o behavior da sua feature compilando só ela, e o CI roda só as features afetadas pelo diff.

### 6.2 Build

- **Mudar uma tela não recompila o presenter**, porque `ui` está acima de `impl`. **Mudar o presenter recompila só o próprio `ui`**, porque State/Action são API do `impl`. Os consumidores das `api`s não são tocados (o ponto de "contratos ABI-finos", estudo de setembro §0, item 5).
- **O eixo headless compila sem o plugin Compose.** É compilação Kotlin pura, mais barata, e para testes basta o target JVM.
- **Convention plugins por tipo** (`reflex.feature.api`, `.impl`, `.ui`, `.testing`, `.robots`) com build scripts mínimos (GOV-12). O tipo do módulo decide plugins e regras, e ninguém escreve `kotlin {}` na mão.

### 6.3 Times e propriedade

- O time de uma feature é dono de `api`, `impl`, `ui`, `testing` e `robots` dela (CODEOWNERS por diretório).
- O dono do domain é dono do schema e dos invariantes (`capability-vs-feature §3.4`).
- O dono da plataforma é dono das portas de SO e dos `fake`s, que são a lista de "bordas" do guard do Reflex.
- **O contrato com o agente é o `ls`.** Mudar State/Action é mudar uma API pública e exige mudar os robots no mesmo PR.

---

## 7. Aplicado ao DeepLink Launcher (versão "ideal", overkill de propósito)

```
:foundation:reflex                     ReflexViewModel, ReflexStore, IntrospectionNode, containers, Navigator
:foundation:reflex-testing             DSL precondition/do/expect, Session, guard
:foundation:coroutines                 dispatchers injetáveis, Clock, IdGenerator
:foundation:designsystem               (ui) tema e componentes
:foundation:ui                         (ui) window size, utilidades Compose

:domain:deeplink:api                   DeepLink, Folder, DeepLinkId, FolderId, repositórios, use cases
:domain:deeplink:impl                  SQLDelight, mappers, LaunchDeepLink (política de histórico em commonMain)
:domain:deeplink:testing               repositório in-memory semeável
:domain:preferences:{api,impl,testing}
:domain:transfer:{api,impl,testing}    import/export (codec único, F9)

:platform:url-opener:{api,impl,fake}   Intent / UIApplication.open / Desktop.browse
:platform:clipboard:{api,impl,fake}    (D-13)
:platform:files:{api,impl,fake}        picker, save, share (D-16)
:platform:shortcuts:{api,impl,fake}    pin, app shortcuts
:platform:app-handlers:{api,impl,fake} PackageManager (Android) / vazio (outros)
:library:device-bridge:{api,impl,fake} adb/xcrun (desktop)
:library:purchase:{api,impl,fake}      RevenueCat
:library:analytics:{api,impl,fake}     Firebase / gravador

:feature:home:{api,impl,ui,testing,robots}          Home + container Tabs (History/Favorites/Folders)
:feature:deeplink-details:{api,impl,ui,robots}      Details (Launch/Edit/Duplicate)
:feature:folders:{api,impl,ui,testing,robots}       FolderDetails, AddFolder, LinkDeepLinkForFolder
:feature:settings:{api,impl,ui,robots}              Settings + sheets
:feature:data-transfer:{api,impl,ui,robots}         Import/Export
:flow:onboarding                                    (se o onboarding passar a cruzar features)

:app:dll:core                          grafo Metro headless, Root Stack, lista de containers
:app:dll:android | :app:dll:ios | :app:dll:desktop
:app:dll:cli                           CLI do agente (core + fakes)
:dev:home-cli | :dev:deeplink-details-cli | …        CLIs por feature
```

Como fica o grafo de features (as arestas são todas para `api`):

```
home:impl ─────────▶ deeplink-details:api, folders:api, settings:api, domain:deeplink:api
deeplink-details:impl ─▶ folders:api (escolher pasta, via Output), home:api (voltar à aba), domain:deeplink:api
folders:impl ──────▶ deeplink-details:api, domain:deeplink:api
settings:impl ─────▶ data-transfer:api, domain:preferences:api, domain:deeplink:api (apagar dados)
data-transfer:impl ─▶ domain:transfer:api
```

`home ⇄ deeplink-details` e `deeplink-details ⇄ folders` são mão dupla de **navegação**, e mesmo assim não há ciclo de módulo, porque cada lado depende só da `api` do outro, e as `api`s só têm chaves com IDs. Hoje o repo não tem nenhuma aresta de volta (`home → settings:api, deeplink:api`; `settings → data-transfer:api, deeplink:api`; `data-transfer → deeplink:api`). O desenho acima mantém isso mesmo quando aparecerem as navegações de volta.

Mudanças em relação ao `api/impl/ui` do [estudo](2026-11-07-reflex-study.md) §6.1:
- `:feature:deeplink` se divide em `:domain:deeplink` (dados) e duas features de tela (`deeplink-details`, `folders`). É a decisão de capability/domain de setembro, agora com mais um motivo: domain é headless de graça.
- `core:*` vira `foundation:*` (sem UI) e `foundation:designsystem`/`ui` (com UI). Assim o nome já diz em que eixo o módulo está.
- `testing`, `robots`, `fake` e `dev:*-cli` aparecem como tipos próprios.
- `:app:core` ganha variante (`:app:dll:*`), preparando a ideia de vários apps no mesmo repo (TAX-12, "multiple applications").

---

## 8. Ordem de migração (a partir do roteiro F0–F5 do estudo)

| Passo | O que muda na modularização | Depende de |
|---|---|---|
| M1 | Convention plugins por tipo e checker de tipos (rodando só em modo relatório) | — |
| M2 | `:foundation:reflex` + `:foundation:reflex-testing` (o spike vira módulo) | F1 |
| M3 | `:domain:deeplink` extraído de `:feature:deeplink` (+`testing`) | M1 |
| M4 | `:platform:*` com `fake` (clipboard, url-opener e files primeiro) | M2 |
| M5 | Split `impl`/`ui` por feature, começando pelas mais simples (settings, data-transfer) | F2 (contrato) |
| M6 | `:app:dll:core` + Navigator do core + containers (F3) | M5 |
| M7 | `robots` por feature + `:app:dll:cli` + `:dev:*-cli` | M6 |
| M8 | Checker em modo bloqueante, teste "sem Compose no classpath headless", Metro no lugar do Koin | M7 |

---

## 9. Custos

Mesmo aceitando overkill, convém registrar o preço:

| Custo | Ordem de grandeza aqui | Mitigação |
|---|---|---|
| Número de módulos | de 30 para ~70 | convention plugins (o build script vira 3 linhas) |
| Tempo de configuração do Gradle | cresce linearmente com módulos (BP-08) | configuration cache e, no futuro, Isolated Projects |
| Boilerplate de chave + fábrica + robot por tela | ~3 arquivos por tela | codegen (Metro tem codegen para Circuit, DI-36, e o mesmo padrão serve para `NodeFactory`) |
| Curva de aprendizado | 5 tipos de módulo por feature | o checker explica a violação, e a skill do agente lista os tipos |
| iOS | o umbrella framework recompila mais do que o Android (`modularization-study §6.4`) | só os módulos headless entram no umbrella dos testes, e os `ui` ficam no shell |

---

## 10. Decisões sugeridas

| ID | Decisão |
|---|---|
| **M-001** | A modularização tem três eixos explícitos (contrato, headless, produção). O tipo do módulo é derivado do path e verificado no build |
| **M-002** | `impl` nunca depende de `impl`. Toda aresta entre features passa por uma `api`, e só shells dependem de `impl` de terceiros |
| **M-003** | `feature:*:impl`, `domain:*`, `platform:*:api` e `foundation:*` (exceto UI) não podem ter Compose no classpath. `ui` é o único tipo de feature com Compose |
| **M-004** | Chaves de tela, Outputs e actions referenciam entidades por ID (value class no domain), nunca por tipo de outra feature |
| **M-005** | O pai cria o filho por chave mais fábrica contribuída. O filho comunica para cima só por `Output` na própria `api` |
| **M-006** | Ciclo entre `api`s se resolve, nesta ordem: extrair para o domain, IDs, Output, stream observável, fundir. Nunca por service locator |
| **M-007** | Cada feature publica `testing` (fakes da api) e `robots` (DSL Reflex). Jornadas cross-feature compõem robots em `:app:*:core` |
| **M-008** | Existe um CLI por app (`:app:*:cli`) e um por feature (`:dev:*-cli`) |
