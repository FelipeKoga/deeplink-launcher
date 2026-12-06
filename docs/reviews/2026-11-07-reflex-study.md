# Reflex no DeepLink Launcher: estudo e análise de viabilidade

Data: 2026-11-07
Fonte: [Reflex: an architecture for building mobile apps with agents](https://shopify.engineering/reflex), Thiago Magalhaes, Shopify Engineering, 2026-11-05.
Documentos irmãos:
- [2026-11-07-reflex-challenges.md](2026-11-07-reflex-challenges.md): registro de desafios D-01…D-29, com evidência, severidade e mitigação.
- [2026-11-07-reflex-spike.md](2026-11-07-reflex-spike.md): relatório do spike executável (patch em [2026-11-07-reflex-spike.patch](2026-11-07-reflex-spike.patch)).

Relação com estudos anteriores: este documento parte da modularização em [2026-09-27-modularization-study.md](2026-09-27-modularization-study.md) (ADR-003, Navigation 3, Metro) e das emendas de [2026-09-27-capability-vs-feature.md](2026-09-27-capability-vs-feature.md). Também cita os achados F1–F14 de [2026-09-19-architecture-review.md](2026-09-19-architecture-review.md) quando o Reflex os resolve ou os reproduz.

---

## 0. Resposta direta

**Dá para fazer Reflex com api/impl? Sim.** O spike provou isso no código atual, sem mover nenhum módulo.

- Os módulos `:feature:*:impl` de hoje já rodam **headless na JVM**. O spike sobe o grafo Koin de produção com fixtures só na borda do SO e dirige `HomeViewModel` e `DeepLinkDetailsViewModel` por um protocolo `ls`/`do` em JSON.
- Seis jornadas completas passaram: lançar, falhar, favoritar, buscar, editar e sugestão de clipboard. Cada uma leva **17–40 ms** (p50), contra os "couple hundred ms" que o artigo cita. Em 20–300 repetições não houve falha intermitente nas jornadas corretas. A única intermitência observada vinha de um bug do app, não do harness (§4.2).
- O spike encontrou **dois bugs reais** que a UI esconde (B1 e B2, §4.2). Um deles grava um deeplink fantasma (`id=""`) no banco. É exatamente a classe de problema que o contrato do Reflex elimina.

**api/impl não é a fronteira do Reflex, mas convive com ela.** A fronteira do Reflex é **core sem UI × UI**. A do api/impl é **contrato × implementação**. São eixos ortogonais. A forma recomendada é acrescentar uma terceira perna `ui` por feature e tirar a UI do `impl`:

```
:feature:<x>:api    contratos, modelos, rotas            (já existe)
:feature:<x>:impl   data + domain + ViewModels + nós de introspecção + DI   ← "core" do Reflex, SEM Compose
:feature:<x>:ui     telas Compose + registro de navegação                 ← "mobile" do Reflex
:app:core           raiz de composição headless: módulos Koin, Navigator com back stack, árvore de foco
:shared             App() Compose, temas, NavDisplay, wiring de plataforma
:tools:reflex-cli   JVM: lê NDJSON do stdin, fala ls/do, usa fixtures + guard
```

O split de `impl`/`ui` serve para **garantir em compilação** a regra "o core não importa UI". Ele não é pré-requisito para começar: o spike roda com Compose no classpath sem nunca inicializá-lo. A ordem certa é **harness primeiro, contrato depois, split por último** (§8).

**Vantagem estrutural sobre a Shopify:** lá o core é escrito duas vezes (Swift e Kotlin) e só os testes são compartilhados. Aqui o core é **commonMain KMP**. Um único ViewModel serve Android, iOS e Desktop, e os testes de comportamento rodam na JVM contra o mesmo código. É "share the code *and* the test". O que sobra de risco por plataforma são as `actual` de borda, que no Reflex ficam atrás de fixtures de qualquer forma (§6.6).

**O custo real não está no CLI, e sim em quatro refactors** (detalhes no registro de desafios):
1. **Navegação de propriedade do core** (D-01, D-02, D-03). Hoje o back stack mora no `NavController` do Compose e o `AppNavigator` é um `Channel` fire-and-forget com um consumidor só.
2. **Contrato único de ViewModel** (D-05…D-12). Só 4 dos 12 ViewModels têm `uiState` + `onAction(sealed)`. Os outros expõem funções soltas, `Channel` de mensagens, `SnackBarDispatcher` global e tipos de biblioteca de UI (`MPFile`).
3. **Estado visível que hoje mora no Compose** (D-10). Exemplos: aba do pager, diálogos de confirmação, tipo de export selecionado, file picker aberto.
4. **Seams de plataforma** (D-13…D-18). `GetDeepLinkFromClipboard` não tem interface e quebra headless, `DriverFactory` é `internal`, a lógica de negócio fica dentro de `LaunchDeepLinkImpl.*` por plataforma e o relógio e o UUID são globais.

---

## 1. O que o Reflex é (resumo fiel do artigo)

O artigo não traz biblioteca nenhuma ("There's no library to publish… This article is the open source"). Reflex é uma **arquitetura** com quatro pilares:

| Pilar | O que o artigo exige |
|---|---|
| **1. Core sem UI** | Tudo exceto as views vive num módulo sem imports de UI e sem código dependente de device ("no `UIKit`, no `android.*`"): ViewModels, serviços, navegação, GraphQL, persistência. O core compila para macOS/JVM. |
| **2. Contrato estrito de ViewModel** | Estilo Elm: *actions in, state out, one `update`, services through the constructor*. `State` é tudo o que a tela mostra, `Action` é a superfície pública (enum), `Message` é a superfície interna (resultado de serviço) e `update(state, message)` é "the only place state ever changes". |
| **3. Introspecção** | Cada ViewModel expõe um nó com `name` (id estável), `state` (JSON), `actions` (closures que chamam `send(action:)`, com schema gerado por macro `@IntrospectionInput`) e `child` (nó focado aninhado). A regra: *"If a user can see it, it's in state. If a user can do it, it's in actions."* Actions não carregam lógica condicional, que fica no `update`. |
| **4. CLI agnóstico de plataforma** | Processo headless que lê comandos NDJSON do stdin: `ls` (nome, estado e ações da tela focada) e `do Action [json]`. Um socket server pequeno, compilado fora do release, liga o mesmo core ao app real. Sem TUI, cores ou spinners ("agents don't care"). |

Estrutura de módulos por plataforma: **Core** (sem UI), **Mobile** (SwiftUI/Compose, depende só do Core) e **CLI** (depende do Core do mesmo jeito que o Mobile, com fixtures no lugar dos serviços reais). "Core knows nothing about Mobile." A injeção é por construtor.

Navegação: o objeto app possui navegadores (Tab, Push, Modal), que possuem listas de rotas, que possuem ViewModels. O CLI sempre foca o nó mais profundo. **Containers emprestam ações para baixo** (o Tab navigator propaga `selectTab`), e ViewModels nunca propagam.

Testes em forma de troféu:
- unit (formatters, parsers) mínimo;
- **behavior via CLI** como a maior parte, com um arquivo de teste que roda inalterado nas duas plataformas;
- integração e performance finas.

SDK de teste em Bun com `precondition` (espera o nó focado) e `do` (executa e espera uma expectativa de estado), as duas com polling de alguns segundos. Uma sessão de behavior instala um **guard que bloqueia toda requisição HTTP do processo e falha mesmo se a exceção for engolida**. Toda dependência externa precisa de fixture.

Números do artigo: **1.700+ testes de comportamento em ~4 min no CI, nas duas plataformas**, e um teste em "a couple hundred milliseconds" headless contra ~2 s no simulador iOS.

Recomendações finais do artigo: separar plataforma do core, padronizar o ViewModel, introspecção como extensão (gerável), árvore com containers propagando, fixtures obrigatórias, *"write skills, not docs"* e remover complexidade só-para-humanos.

---

## 2. Onde o DeepLink Launcher está hoje em relação a cada pilar

### 2.1 Pilar 1: core sem UI

| Item | Estado atual | Evidência |
|---|---|---|
| ViewModels em `commonMain` KMP | ✅ Todos os 12 | `feature/*/impl/src/commonMain/.../ui/**/*ViewModel.kt` |
| ViewModels sem import de Compose | ✅ Nenhum VM importa `androidx.compose` | grep |
| **Tipos de estado sem Compose** | ⚠️ `DeepLinkDetailsUiState` importa `androidx.compose.runtime.Immutable` | `deeplink/impl/.../deeplinkdetails/state/DeepLinkDetailsUiState.kt:3` |
| **Estado vindo de módulo de UI** | ⚠️ `HomeViewModel` e `LinkDeepLinkForFolderViewModel` usam `DeepLinkInputState` e `MAX_FOLDER_PREVIEW_ICONS` de `:feature:deeplink:ui-component` (módulo Compose) | `HomeViewModel.kt:20-21` |
| **Tipo de biblioteca de UI em VM** | ❌ `ImportViewModel.import(MPFile<Any>)`, do file picker Compose | `ImportViewModel.kt:5,28` |
| Módulo "core" separado | ❌ `impl` aplica o plugin `composeMultiplatform` e mistura `ui/` (telas) com `ui/` (VMs) no mesmo pacote | `feature/*/impl/build.gradle.kts` |
| Raiz de composição headless | ❌ `AppInitializer` (`:shared`) usa `startKoin` global e configura `ComposeStabilityAnalyzer` | `AppInitializer.kt:33,58` |
| Navegação no core | ❌ O back stack mora no `NavController` (Compose). `AppNavigator` é `Channel` | `App.kt:54`, `AppNavigator.kt:21` |

**Conclusão:** o "core" já existe *de fato* (commonMain, sem Compose nos VMs), mas não *de direito*: nada impede uma tela de vazar para o VM, e a navegação está do lado errado.

### 2.2 Pilar 2: contrato de ViewModel

| ViewModel | Superfície pública atual | Forma Reflex? |
|---|---|---|
| `HomeViewModel` | `uiState`, `onAction(HomeAction)` | ≈ sim (estado derivado por `combine`) |
| `DeepLinkDetailsViewModel` | `uiState`, `messages` (Channel), `onAction(DeepLinkDetailsAction)`, `AppNavigator by` | parcial |
| `FolderDetailsViewModel` | `uiState`, `onAction` | ≈ sim |
| `LinkDeepLinkForFolderViewModel` | `uiState`, `onAction` | ≈ sim |
| `AddFolderViewModel` | `uiState`, `onNameChanged`, `onDescriptionChanged`, `add` | não |
| `SettingsViewModel` | `messages`, `isPurchaseAvailable`, `navigateToStore`, `navigateToGithub`, `AppNavigator by` | não |
| `ProductsViewModel` | `products`, `purchase(Product)` + `SnackBarDispatcher` | não |
| `AppThemeViewModel` | `appTheme`, `update` | não |
| `SuggestionsOptionViewModel` | `enabled`, `update` | não |
| `DeleteDataViewModel` | `delete` (sem estado) | não |
| `ImportViewModel` | `import(MPFile)` + `SnackBarDispatcher`, `AppNavigator by` | não |
| `ExportViewModel` | `preview`, `export`, `requestPermission` + `SnackBarDispatcher`, `AppNavigator by` | não |

Nenhum tem `update(state, message)` único. O estado é sempre `combine(...)` de vários `MutableStateFlow` mais `stateIn(WhileSubscribed)`. O spike mostrou que esse desenho gera os bugs B1 e B2 (§4.2).

### 2.3 Pilar 3: introspecção

Inexistente. Ingredientes disponíveis:
- **Rotas já são `@Serializable`** (`AppRoute` e `*RouteEntryPoint`), o que dá o `name` estável e argumentos em JSON.
- **Actions são `sealed interface`** nos 4 VMs "quase Reflex". Com `@Serializable` viram JSON polimórfico de graça, e o `SerialDescriptor` dá o schema. É o equivalente Kotlin ao macro `@IntrospectionInput`.
- Barreiras: actions carregam **objetos de domínio inteiros** (`HomeAction.ToggleFavorite(deepLink: DeepLink)`, `LaunchAction.ToggleFolder(folder: Folder)`) em vez de IDs. O estado tem `ImmutableList`, `DeepLinkIcon(ByteArray)` e `LocalDateTime`, que precisam de serializers.

### 2.4 Pilar 4: CLI

Inexistente, mas o terreno é favorável:
- **Já existe target `jvm()` em todos os módulos KMP** (por causa do `:desktopApp`). O CLI é "só mais um app JVM".
- **SQLDelight tem driver JDBC** (in-memory funciona, provado no spike) e **DataStore aceita arquivo temporário**.
- **O app quase não faz I/O de rede**. As bordas são processos (`adb`/`xcrun` via `:library:device-bridge`), `Desktop.browse`, clipboard, file picker, share, RevenueCat e Firebase. Fixtures aqui são **sementes de estado local**, bem mais simples que as dúzias de respostas GraphQL por jornada da Shopify.
- Existe um fluxo Maestro (`maestro/flow.yaml`), que vira a camada fina de integração do troféu.

---

## 3. Por que vale a pena neste app

1. **Velocidade do loop do agente.** Medido no spike: sessão completa (Koin + SQLite + DataStore + primeiro estado) em **~270 ms**, jornada em **17–40 ms** e REPL persistente sem custo de Gradle. Via `./gradlew` cada invocação custa ~3 s (warm). Por isso o CLI precisa de `installDist` e sessão persistente.
2. **Determinismo.** Sem emulador, sem adb, sem animação. Seis jornadas × 20–300 repetições, 100% verdes, depois de corrigir o que era bug do app.
3. **Achar bug de verdade.** Em poucas horas o harness reproduziu um bug de corrupção de dados (B2) que o review de setembro só previa em teoria (F12).
4. **KMP multiplica o retorno.** Um teste cobre a lógica que roda em Android, iOS e Desktop.
5. **Encaixa no roteiro existente.** Navigation 3 e um contrato de VM uniforme já eram recomendados (`modularization-study §6.2`). O Reflex dá um critério objetivo para essas mudanças: "o CLI consegue dirigir esta tela?".

---

## 4. O que o spike provou

Detalhes, números e como reproduzir estão em [2026-11-07-reflex-spike.md](2026-11-07-reflex-spike.md). Resumo:

### 4.1 Viabilidade

- Um módulo JVM (`:tools:reflex-spike`) que depende de `:feature:home:impl` e `:feature:deeplink:impl` **reusa os módulos Koin de produção** (`deepLinkModule`, `homeModule`, `databaseModule`, `preferencesModule`, `navigationModule`…). Só sobrescreve as bordas: DB in-memory, DataStore temporário, `DeviceBridge` fake (com `Process` fake), `DeepLinkTargetStateManager`, `AnalyticsTracker` gravador e clipboard local.
- A `LaunchDeepLinkImpl.jvm` **real** roda e chega até o `DeviceBridge` fake. Fixture na borda mais baixa, não no use case.
- Back stack de propriedade do core: o spike consome `AppNavigator.destination`, empilha entradas com `ViewModelStore` próprio e chama `clear()` no pop. Isso exercita `viewModelScope` e o cancelamento corretos.
- Árvore de foco com ação emprestada pelo container (`back`), `ls` em JSON e `do` com polling estilo `precondition/do`.
- Guard: `SecurityManager` (JDK 17) bloqueia `exec` e conexões não-loopback e registra a violação mesmo engolida. Verificado com um `ProcessBuilder("adb")` dentro de `runCatching`.

### 4.2 Bugs encontrados (reais, não do harness)

| ID | Bug | Reprodução | Relação |
|---|---|---|---|
| **B1** | `HomeViewModel.launchDeepLink()` lê o link de `uiState.value.deepLinkInputState.text` (`HomeViewModel.kt:153`), que é **derivado** via `combine`+`stateIn`, e não de `launchInput` (a fonte da verdade). `OnInputChanged` seguido de `LaunchInputDeepLink` no mesmo turno do dispatcher lança `""` e mostra "No app found to handle this deep link: " com o link vazio. | 69/70 falhas (corrida, quase determinística) | A UI esconde o bug porque sempre há um frame entre digitar e tocar. Agentes, automação e colar-e-lançar não têm esse frame. |
| **B2** | `DeepLinkDetailsViewModel` age sobre `deepLink.value`, cujo `initialValue` é `DeepLink.empty` (`DeepLinkDetailsViewModel.kt:82`). Uma action antes do carregamento (ex.: `ToggleFavorite`, `:248-252`) faz `upsert` de um **DeepLink com `id=""` e `link=""`**, que aparece em Histórico e Favoritos. | 41/41 falhas (determinística) | Materializa o F12 do review de setembro ("missing IDs cannot expose enabled actions for an empty entity"). Agora há reprodução executável. |

As duas são consequência direta de **estado derivado + valor inicial fictício**, e o contrato Reflex (estado único mutado só por `update`, com `Loading` explícito) as elimina por construção (§6.2).

### 4.3 O que o spike **não** conseguiu fazer de forma limpa (e por quê importa)

- **Visibilidade `internal`.** `DeepLinkDetailsViewModel` e suas actions são `internal` a `:feature:deeplink:impl`. Um módulo externo (CLI) só os alcança por reflexão. **Conclusão de design:** o nó de introspecção tem que viver **dentro do `impl`**, ao lado do VM, e ser contribuído para um registro, como hoje os `NavigationGraph` são contribuídos via Koin.
- **`GetDeepLinkFromClipboard`** é `expect/actual class` (sem interface) que pega o clipboard do sistema **no construtor**. Headless, `HeadlessException` derruba a criação do `HomeViewModel` inteiro. O spike precisou de `Unsafe.allocateInstance` para trocar o campo. Uma implementação real precisa de interface.
- **`SavedStateHandle.toRoute()`.** Os VMs de detalhe leem a rota do `SavedStateHandle` com a API do Navigation. O spike emulou as chaves (`id`, `showFolder`). Funciona, mas acopla o VM ao formato interno do NavHost.
- **`WhileSubscribed`.** Sem coletor, `uiState.value` fica no `initialValue` para sempre (`--no-collect`: texto `''` 500 ms depois do `OnInputChanged`). O host do CLI precisa manter a entrada focada inscrita, ou o contrato precisa trocar de modelo.
- **`Dispatchers.Main`.** Ausente na JVM headless (`--no-main` derruba o processo). O CLI instala um Main single-thread, que é o modelo de thread correto para o core.

---

## 5. A pergunta "api/impl ou outra?" analisada a fundo

> Esta seção trata do mínimo adequado para o tamanho atual do app. O desenho ideal para escala, com a análise de dependências cíclicas, está em [2026-11-07-reflex-modularization-at-scale.md](2026-11-07-reflex-modularization-at-scale.md).

### 5.1 Alternativas

| # | Desenho | Garante "core sem UI"? | Custo | Veredito |
|---|---|---|---|---|
| **A** | **api / impl (sem Compose) / ui** por feature, mais `:app:core` | ✅ em compilação: `impl` sem plugin compose, e `ui` é o único que aplica | +1 módulo por feature (4) + `:app:core` + `:tools:reflex-cli` + `:testing:*` | **Recomendado** |
| B | api/impl intocado + regra de pacote (`ui/screen` × `presentation/`) verificada por Konsist/ArchUnit | ⚠️ por teste, não por compilador. Compose continua no classpath do CLI | zero módulo novo | **Fase de transição** (F1–F2) |
| C | Um `:core` monolítico como a Shopify | ✅ | desfaz a modularização e o ADR-003 | Rejeitado |
| D | api / data / presentation / ui (4 pernas) | ✅ | 2 módulos novos por feature; o app tem 4 features e 12 telas | Excesso para o tamanho atual. Revisitar se o domínio `deeplink` virar tier próprio (`capability-vs-feature §6`) |
| E | VMs no `api` | — | quebra a regra "api só contrato" | Rejeitado |

### 5.2 Por que A é "api/impl" e não outra coisa

- O ADR-003 cria `:api` quando há **consumidor + substituição ou fronteira**. O Reflex cria exatamente uma **substituição** nova: o mesmo `impl` é consumido pela UI Compose **e** pelo CLI com fixtures. Isso fortalece o critério do api/impl em vez de competir com ele.
- O `:ui` não é um novo "api". Ele é um segundo **consumidor** do `impl`, como o CLI. A dependência fica `ui → impl → api`, e `:shared`/`:app:core` amarram tudo.
- Regras de dependência resultantes:

```
feature:x:api   → core:* (sem compose)
feature:x:impl  → feature:x:api, outras features :api, core:* (sem compose), library:*:api
feature:x:ui    → feature:x:impl (só nós/VMs públicos ao ui), core:designsystem, core:ui, ui-component
app:core        → todos feature:*:impl, core:navigation, library:*:api
shared          → app:core, todos feature:*:ui, library:*:impl
tools:reflex-cli→ app:core, testing:fixtures      (nunca :ui, nunca compose)
```

- Para que `:ui` alcance VMs `internal` do `impl` há duas saídas: tornar VMs e estado `public` (com `explicitApi`, que já é usado) ou usar o friend-module do Kotlin (`-Xfriend-paths`, frágil em KMP). Recomendado: **VM, State e Action públicos e implementações de serviço `internal`**. O contrato da tela vira API do `impl`, e é justamente isso que o Reflex quer exposto.

### 5.3 E o `ui-component`?

`:feature:deeplink:ui-component` hoje contém **estado** (`DeepLinkInputState`) e **constante de domínio** (`MAX_FOLDER_PREVIEW_ICONS`) usados por VMs. Esses dois vão para `:feature:deeplink:api` (ou para `impl` da feature dona), e o `ui-component` fica só com Composables. É pré-requisito para que `impl` não dependa de nada Compose (D-06).

---

## 6. Desenho-alvo

### 6.1 Árvore de módulos

```
:feature:home:{api, impl, ui}
:feature:deeplink:{api, impl, ui, ui-component}
:feature:settings:{api, impl, ui}
:feature:data-transfer:{api, impl, ui}
:core:reflex                 ← contrato ReflexViewModel, IntrospectionNode, Navigator/containers (sem compose)
:core:navigation             ← AppRoute + Navigator com back stack em StateFlow (sem compose); NavigationGraph Compose → :shared/ui
:core:database:testing       ← driver in-memory público
:core:preferences:testing    ← DataStore temporário
:library:*:testing           ← fakes de DeviceBridge, Purchase, Analytics gravador
:app:core                    ← raiz headless: lista de módulos Koin, Session/AppRoot, árvore de foco
:shared                      ← App() Compose, NavDisplay ligado ao Navigator do core
:tools:reflex-cli            ← main JVM, NDJSON stdin/stdout, guard, `installDist`
:tools:reflex-behavior       ← suíte de comportamento (jvmTest), DSL precondition/do
```

### 6.2 Contrato de ViewModel

Mínimo obrigatório (o que o CLI precisa):

```kotlin
// :core:reflex
public interface ReflexViewModel<S : Any, A : Any> {
    public val state: StateFlow<S>      // estado único, verdadeiro, nunca derivado com stateIn(WhileSubscribed)
    public fun send(action: A)          // única entrada pública
}
```

Base recomendada (o que elimina B1/B2): estado em `MutableStateFlow` como **fonte da verdade**, mutação só em `update`, e resultados de serviço voltando como `Message`:

```kotlin
public abstract class ReflexStore<S : Any, A : Any, M : Any>(initial: S) : ViewModel(), ReflexViewModel<S, A> {
    private val _state = MutableStateFlow(initial)
    final override val state: StateFlow<S> = _state

    final override fun send(action: A) = dispatch(onAction(action))
    protected fun dispatch(message: M) { _state.update { reduce(it, message) }; effects(message) }

    protected abstract fun onAction(action: A): M            // Action pública → Message interna
    protected abstract fun reduce(state: S, message: M): S   // "the only place state ever changes"
    protected open fun effects(message: M) {}                // chama serviços; resultados voltam via dispatch(...)
}
```

Aplicado ao Home (trecho), o B1 desaparece porque o link é lido do estado que o próprio `reduce` acabou de escrever, de forma síncrona:

```kotlin
@Serializable sealed interface HomeAction {
    @Serializable data class InputChanged(val text: String) : HomeAction
    @Serializable data object LaunchInput : HomeAction
    @Serializable data class ToggleFavorite(val deepLinkId: String) : HomeAction   // ID, não objeto
    @Serializable data class SelectTab(val tab: HomeTab) : HomeAction              // aba sai do pager e entra no estado
}
```

Para o Details, o B2 desaparece com estado explícito:

```kotlin
@Serializable sealed interface DeepLinkDetailsState {
    @Serializable data object Loading : DeepLinkDetailsState    // nenhuma action de edição disponível
    @Serializable data object NotFound : DeepLinkDetailsState
    @Serializable data class Launch(/* … */) : DeepLinkDetailsState
    /* Edit, Duplicate */
}
```

Decisão pragmática: **o `ReflexViewModel` é obrigatório já na F2. O `ReflexStore` com `reduce` é obrigatório para telas novas e para as telas com bugs de corrida** (Home e Details). As outras podem migrar depois. As telas de settings são triviais e cabem num `reduce` de 5 linhas.

### 6.3 Introspecção sem boilerplate: kotlinx.serialization

O equivalente Kotlin do macro da Shopify é `@Serializable` em `State` e `Action`. Um nó genérico serve todas as telas:

```kotlin
public class ReflexNode<S : Any, A : Any>(
    override val name: String,                 // = nome serial da rota
    private val vm: ReflexViewModel<S, A>,
    private val stateSerializer: KSerializer<S>,
    private val actionSerializer: KSerializer<A>,   // sealed → polimórfico
) : IntrospectionNode {
    override fun state(): JsonElement = json.encodeToJsonElement(stateSerializer, vm.state.value)
    override fun actions(): List<ActionSchema> = actionSerializer.descriptor.subclasses()   // nome + campos + tipos
    override fun send(name: String, args: JsonObject) = vm.send(json.decodeFromJsonElement(actionSerializer, args.withType(name)))
}
```

Cada `impl` contribui com uma fábrica por rota, como hoje faz com `NavigationGraph`:

```kotlin
singleOf(::DeepLinkReflexNodes) bind ReflexNodeFactory::class   // route → ViewModel + ReflexNode
```

Pontos de atenção:
- `ImmutableList` precisa de serializer custom (um só, em `:core:reflex`).
- `DeepLinkIcon(ByteArray)` vira `"<n bytes>"` ou hash. O estado para agente não precisa de pixels.
- `LocalDateTime` já tem serializer no kotlinx-datetime, mas o valor depende do relógio (D-17).
- `@Immutable` do Compose sai dos tipos de estado. A estabilidade vem de `kotlinx.collections.immutable` mais o stability config do compiler (D-06).
- KSP só se o boilerplate de `ReflexNodeFactory` incomodar. Não é necessário no início.

### 6.4 Navegação de propriedade do core

```kotlin
// :core:navigation (sem compose)
public interface Navigator {
    public val backStack: StateFlow<List<NavEntry>>     // observável por UI, CLI e bridge ao mesmo tempo
    public fun push(route: AppRoute)
    public fun pop()
}
public class NavEntry(public val route: AppRoute, public val presentation: Presentation /* Screen | Sheet */, public val store: ViewModelStore)
```

- **O core cria o ViewModel de cada entrada** (via `ReflexNodeFactory`) e o guarda no `ViewModelStore` da entrada. No `pop`, `store.clear()`. A UI **pega o VM da entrada** em vez de `koinViewModel()`.
- **A rota vai por construtor** (`parametersOf(route)`), e não por `SavedStateHandle.toRoute()` (D-04).
- **Containers:** `Stack` raiz, `Sheet` (os `dialog<…>` de hoje: DeepLinkDetails, AddFolder, os 4 sheets de settings) e `Tabs` no Home. O Tabs empresta `selectTab` para o nó de cada aba. O `back` é emprestado pelo Stack/Sheet. Os ViewModels não propagam nada.
- **Navigation 3** casa com isso porque o back stack é uma lista do app. O `NavDisplay` recebe a lista e o `:shared` adapta `StateFlow<List<NavEntry>>` → `SnapshotStateList`. Com Navigation 2 isso exige sincronização bidirecional com o `NavController`, que é frágil. **Recomendação: fazer o Reflex F3 junto com a migração para Navigation 3** que o estudo de modularização já propunha.
- Analytics de tela (F14 do review) passa a ser derivado do `backStack` do core, o que elimina a cadeia de `runCatching { toRoute<…>() }` em `ScreenAnalytics.kt`.

### 6.5 Eventos one-shot → estado

O que hoje é "fire and forget" passa a ser estado observável:

| Hoje | Reflex |
|---|---|
| `DeepLinkDetailsViewModel.messages` (Channel) | `state.message: String?` + action `DismissMessage` |
| `SettingsViewModel.messages` | idem |
| `SnackBarDispatcher` global (Import, Export, Products) | nó raiz `App` com `state.snackbar` + `DismissSnackbar`. O `ls` mostra o root e o nó focado |
| `AppNavigator.destination` (Channel) | `Navigator.backStack` (StateFlow) |
| Diálogos `remember { mutableStateOf(false) }` | `state.confirmDelete: Boolean` + actions `RequestDelete`, `ConfirmDelete`, `CancelDelete` |

### 6.6 Fixtures, guard e determinismo

- **Fixture na borda mais baixa possível.** O spike provou o valor disso: a `LaunchDeepLinkImpl` real rodou e só o `DeviceBridge` foi fake. Para isso a lógica de negócio que hoje se repete nas três `LaunchDeepLinkImpl.*` (upsert de `lastLaunchedAt`, `*.kt:20/33/63`) sobe para `commonMain`, e as `actual` ficam só com "abrir URL" (D-15, já apontado em F7).
- **Fail-by-default.** Toda fixture sem resposta configurada falha o teste, como o guard da Shopify. Lista completa das bordas em D-13…D-18.
- **Guard em três camadas:** (1) as fixtures substituem todas as portas; (2) `SecurityManager` enquanto o toolchain for JDK 17 (o JEP 411 o depreca e o JDK 24 o desliga de vez); (3) regra estática (Konsist) proibindo `java.net`, `ProcessBuilder`, `java.awt.Desktop` e `Toolkit` fora de adaptadores marcados.
- **Determinismo:** injetar `Clock` (hoje `currentLocalDateTime` é global, `CurrentTime.kt:7`) e gerador de ID (`Uuid.random()` no VM). Injetar dispatchers (`AppCoroutineScope` fixa `Dispatchers.Main`, `AppCoroutineScope.kt:9`, e há 6 `Dispatchers.IO/Default` em `impl`). O debounce de 300 ms é aceitável (jornada de edição em ~335 ms), mas pode virar parâmetro.

### 6.7 CLI e skill para agentes

- `:tools:reflex-cli` com `installDist`, para não pagar ~3 s de Gradle por comando. Sessão persistente lendo NDJSON:
  - `{"cmd":"ls"}` → `{"name","stack","state","actions":[{name, fields}]}`
  - `{"cmd":"do","action":"InputChanged","args":{"text":"…"}}`
  - `{"cmd":"wait","until":{"path":"name","equals":"DeepLinkDetails"},"timeoutMs":2000}` (o `precondition` do artigo)
  - `{"cmd":"fixture", …}` para semear DB, clipboard, links abríveis e respostas de purchase.
- Saída só JSON, sem cor. Erros também em JSON (já é assim no spike).
- **Skill, não doc:** `.claude/skills/reflex-cli/SKILL.md` ensina o loop "ls → do → ls", como escrever uma jornada e onde ficam as fixtures.
- **Bridge para o app real (opcional, F5):** o mesmo protocolo via socket localhost, só em `androidDebug`/flag no desktop/`#if DEBUG` no iOS. Só funciona depois da F3, porque hoje o `Channel` do navigator tem um consumidor só e a UI e o bridge brigariam por ele (D-02).

### 6.8 Testes

| Camada | Ferramenta | Conteúdo |
|---|---|---|
| Unit | `kotlin.test` | parsers (`AdbParserTest` e `XcrunParserTest` já existem), formatters, `reduce` puros |
| **Behavior** (o grosso) | `:tools:reflex-behavior` em `jvmTest`, DSL `precondition`/`do`/`expect` (porte direto do SDK Bun para Kotlin) | toda jornada de usuário, validação, navegação, analytics (o gravador do spike já permite afirmar eventos) |
| Integração fina | Maestro (`maestro/flow.yaml`) | smoke por plataforma: as `actual` reais (Intent, PackageManager, UIApplication) |

O CI precisa rodar a camada behavior em todo PR. Hoje o CI não roda nem os testes existentes (F13).

---

## 7. Riscos e trade-offs

| Risco | Mitigação |
|---|---|
| Refactor de navegação grande e arriscado | Fazer junto com Navigation 3 (já planejado). Telas migram uma a uma: o `ReflexNodeFactory` aceita "rota opaca" (o spike já faz isso) até a tela migrar |
| Mais módulos (+4 `ui`, +`app:core`, +`reflex`, +`testing`) | Convention plugin `deeplinkLauncher.feature.ui` e `…feature.impl` (sem compose). O ganho de build incremental compensa: mudar tela não recompila VM |
| `public` em VM/State/Action amplia a API do `impl` | É a API certa (contrato de tela). `explicitApi` continua, e serviços e repos seguem `internal` |
| Testes JVM não cobrem `actual` de iOS/Android | É assim por desenho: as `actual` ficam finas (D-15), e o Maestro cobre o resto |
| Fixtures grandes | Aqui são sementes de DB e config local, bem menores que GraphQL. O `fixture` no CLI permite semear por comando |
| `SecurityManager` vai sumir | É a camada 2 de 3. Quando o toolchain subir para 21+, ela sai (com flag até o 23) e as camadas 1 e 3 continuam |
| O agente "otimiza para o CLI" e esquece a UI | Regra do artigo: actions sem lógica, e a UI só chama `send`. O Konsist verifica que o `ui` não chama nada além de `state` e `send` |

---

## 8. Roteiro

| Fase | Entrega | Critério de pronto | Tamanho |
|---|---|---|---|
| **F0 (feito)** | Spike `:tools:reflex-spike` (patch) | 6 jornadas verdes, 2 bugs reproduzidos | — |
| **F1: harness** | `:tools:reflex-cli` (installDist) + `:app:core` mínimo + `:core:*:testing` + Main dispatcher + guard. Nós de Home e Details **dentro** dos `impl`. Interface para clipboard, `DriverFactory` testável. **Corrigir B1 e B2** com teste de regressão | As jornadas do spike rodam como `jvmTest` no CI | M |
| **F2: contrato** | `:core:reflex` com `ReflexViewModel` + `ReflexNode` serializável. Migrar os 12 VMs (Settings/Import/Export/Products/AddFolder primeiro, por serem triviais). Eventos → estado. Estado de UI (abas, diálogos, tipo de export, picker) → VM. Actions com IDs | `ls` funciona em toda rota. O Konsist proíbe superfície pública fora de `state`/`send` | L |
| **F3: navegação** | `Navigator` com `backStack: StateFlow`, ViewModels criados pelo core por entrada, containers Stack/Sheet/Tabs, Navigation 3 no `:shared` | Jornadas cruzando features (Home → Details → Folder → back) no CLI. A UI não usa mais `koinViewModel()` | L |
| **F4: enforcement** | Split `impl` → `impl` (sem compose) + `ui`. `ui-component` sem estado. Convention plugins. Regras Konsist/DAGP | `:tools:reflex-cli` resolve sem nenhum artefato `org.jetbrains.compose*` no classpath | M |
| **F5: agentes** | Skill `reflex-cli`. Bridge de debug para o app real. Maestro reduzido a smoke | Um agente implementa uma feature pequena usando só o CLI, e o Maestro só confirma | S–M |

Ordem justificada: F1 já entrega valor (bugs, testes rápidos) sem mexer em arquitetura. F2 é pré-requisito de introspecção uniforme. F3 é o refactor caro e tem que vir depois do contrato, para mover VMs já padronizados. F4 só tranca o que já está limpo.

---

## 9. Decisões sugeridas (ADRs)

| ADR | Decisão |
|---|---|
| **R-001** | A fronteira Reflex é `impl` (sem Compose) × `ui`, dentro do api/impl existente. Um módulo `:ui` por feature quando a feature tem tela |
| **R-002** | Toda tela expõe `ReflexViewModel<State, Action>`: `state` único + `send`. Telas novas e com corrida usam `ReflexStore` (reduce único). Nada de `Channel` ou eventos one-shot públicos |
| **R-003** | Introspecção por `@Serializable` em State e Action, com nó genérico e fábrica contribuída por feature via DI. Actions referenciam entidades por ID |
| **R-004** | O back stack pertence ao core (`StateFlow<List<NavEntry>>`). O core cria os ViewModels por entrada. A UI renderiza (Navigation 3) |
| **R-005** | Toda borda de SO/rede/tempo/ID é porta com fixture fail-by-default. Lógica de negócio não mora em `actual` |
| **R-006** | O CLI é JVM, NDJSON stdin/stdout, só JSON e sessão persistente. A skill de agente é a documentação primária |
| **R-007** | A camada behavior via CLI é a principal suíte do app e roda em todo PR. O Maestro fica como smoke por plataforma |

---

## 10. Itens não verificados

- **Bridge com o app real** (socket em debug): não prototipado. Depende da F3.
- **Navigation 3 + core-owned back stack com sheets** (`ModalBottomSheet` como entrada): desenho proposto, não prototipado.
- **Telas de settings, import/export e LinkDeepLinkForFolder no CLI:** só análise estática. Import/Export dependem de `core:file` (picker/save/share) e precisam das portas de D-16.
- **Custo de build do split `impl`/`ui`:** não medido. A expectativa (mudança de tela não recompila VM) segue o raciocínio de `modularization-study §0` (item 5, contratos ABI-finos), mas iOS (umbrella) se beneficia menos.
- **Tempo da suíte completa no CI:** o spike mediu p50 de 17–40 ms por jornada saudável, incluindo criar e fechar a sessão, numa máquina local (Apple M2). Uma estimativa grosseira para 200 jornadas fica abaixo de 30 s por plataforma-alvo de lógica (a JVM cobre todas). Não medido em CI.
