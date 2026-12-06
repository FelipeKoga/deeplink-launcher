# Reflex no DeepLink Launcher: registro de desafios

Data: 2026-11-07
Contexto: [2026-11-07-reflex-study.md](2026-11-07-reflex-study.md) (análise e desenho-alvo) e [2026-11-07-reflex-spike.md](2026-11-07-reflex-spike.md) (prova executável).

Cada desafio tem:
- **Evidência:** arquivo e linha no código atual (`main` @ `ce70ebe5`).
- **Status:** 🧪 *verificado no spike* (reproduzido ou contornado em execução) ou 🔍 *análise estática*.
- **Severidade para o Reflex:** 🔴 bloqueia ou causa bug real · 🟠 exige refactor relevante · 🟡 ajuste localizado.
- **Fase:** do roteiro do estudo (§8): F1 harness · F2 contrato · F3 navegação · F4 enforcement · F5 agentes.

## Índice

| ID | Tema | Desafio | Sev. | Status | Fase |
|---|---|---|---|---|---|
| D-01 | Navegação | Back stack mora no `NavController` do Compose | 🔴 | 🧪 | F3 |
| D-02 | Navegação | `AppNavigator` é `Channel` com um consumidor só | 🔴 | 🧪 | F3 |
| D-03 | Navegação | ViewModels criados pela UI (`koinViewModel()` no NavGraph) | 🟠 | 🧪 | F3 |
| D-04 | Navegação | VMs leem a rota via `SavedStateHandle.toRoute()` | 🟡 | 🧪 | F3 |
| D-05 | Navegação | VMs expõem `navigate()` público via `AppNavigator by` | 🟡 | 🔍 | F2 |
| D-06 | Contrato | Tipos de UI dentro do estado/VM (`ui-component`, `@Immutable`, `MPFile`) | 🟠 | 🔍 | F2/F4 |
| D-07 | Contrato | 8 de 12 VMs sem a forma `state` + `send` | 🟠 | 🔍 | F2 |
| D-08 | Contrato | Ação lê estado derivado → **bug B1** | 🔴 | 🧪 | F1 |
| D-09 | Contrato | `initialValue` fictício → **bug B2** e `ls` mentiroso | 🔴 | 🧪 | F1 |
| D-10 | Contrato | Estado visível guardado no Compose (abas, diálogos, seleção) | 🟠 | 🔍 | F2 |
| D-11 | Contrato | Eventos one-shot (`Channel`, `SnackBarDispatcher`) | 🟠 | 🔍 | F2 |
| D-12 | Contrato | Actions carregam objetos de domínio inteiros | 🟡 | 🧪 | F2 |
| D-13 | Plataforma | `GetDeepLinkFromClipboard` sem interface quebra headless | 🔴 | 🧪 | F1 |
| D-14 | Plataforma | `DriverFactory` `internal`, DB e DataStore em disco real | 🟠 | 🧪 | F1 |
| D-15 | Plataforma | Lógica de negócio dentro de `actual` (`LaunchDeepLinkImpl.*`) | 🟠 | 🧪 | F1/F2 |
| D-16 | Plataforma | Bordas ainda sem porta/fixture (file, share, pin, handlers, purchase) | 🟠 | 🔍 | F2 |
| D-17 | Plataforma | Relógio e UUID globais (não determinísticos) | 🟡 | 🧪 | F1 |
| D-18 | Plataforma | `DeepLinkTargetStateManager` só existe na JVM | 🟡 | 🧪 | F1 |
| D-19 | Infra | `Dispatchers.Main` ausente headless, dispatchers fixos | 🟠 | 🧪 | F1 |
| D-20 | Infra | `stateIn(WhileSubscribed)` congela sem coletor | 🟠 | 🧪 | F1/F2 |
| D-21 | Infra | Raiz de composição global e acoplada à UI (`AppInitializer`) | 🟠 | 🧪 | F1 |
| D-22 | Infra | `internal` impede introspecção fora do `impl` | 🟠 | 🧪 | F1 |
| D-23 | Infra | Guard na JVM depende de `SecurityManager` (em extinção) | 🟡 | 🧪 | F1 |
| D-24 | Infra | Custo de invocação via Gradle (~3 s) | 🟡 | 🧪 | F1 |
| D-25 | Build | Split `impl`/`ui` e convention plugins | 🟠 | 🔍 | F4 |
| D-26 | Testes | Debounce e tempo real nas jornadas | 🟡 | 🧪 | F2 |
| D-27 | Agentes | Bridge para o app real (socket só em debug, 3 plataformas) | 🟠 | 🔍 | F5 |
| D-28 | Testes | `actual` de Android/iOS ficam fora do CLI | 🟡 | 🔍 | F5 |
| D-29 | Testes | CI não roda testes hoje | 🟠 | 🔍 | F1 |

---

## Navegação

### D-01: O back stack mora no `NavController` do Compose 🔴 🧪

**Evidência:** `shared/.../App.kt:54`. `App()` coleta `appNavigator.destination` e chama `navController.navigate(route)` / `popBackStack()`. O estado de "qual tela está aberta" só existe dentro do `NavHost`.

**Por que bloqueia:** o pilar 4 do Reflex ("o CLI sempre foca o nó mais profundo") exige que o **core** saiba a pilha. Sem Compose não existe pilha.

**No spike:** o `Session` reconstrói a pilha consumindo o mesmo `Channel` (`Session.kt`, bloco `init`). Funciona só porque, no CLI, não há UI competindo (ver D-02).

**Mitigação:** `Navigator` em `:core:navigation` com `backStack: StateFlow<List<NavEntry>>`. A UI renderiza a lista (Navigation 3 `NavDisplay`, adaptando para `SnapshotStateList` no `:shared`). Fazer junto com a migração para Navigation 3 já recomendada em `2026-09-27-modularization-study.md §6.2`.

### D-02: `AppNavigator` é `Channel` com um consumidor só 🔴 🧪

**Evidência:** `core/navigation/.../AppNavigator.kt:21`, `Channel<AppRoute>(Channel.UNLIMITED)` exposto com `receiveAsFlow()`.

**Impacto:**
- Cada rota é entregue a **um** coletor. Se a UI e um bridge de debug (D-27) coletarem ao mesmo tempo, cada um recebe metade das navegações.
- Não há replay: quem se inscreve depois não sabe onde o app está.
- `navigate()` faz `appCoroutineScope.launch { send }`, ou seja, a navegação é assíncrona até em relação ao próprio VM.

**Mitigação:** D-01. A navegação vira estado (`StateFlow`), e `push`/`pop` passam a ser síncronos no Main do core.

### D-03: ViewModels criados pela UI 🟠 🧪

**Evidência:** `feature/deeplink/impl/.../navigation/DeepLinkNavigationGraph.kt` (`dialog<…> { DeepLinkDetailsBottomSheet(viewModel = koinViewModel()) }`), igual nos outros três `*NavigationGraph`.

**Impacto:** o ciclo de vida do VM pertence ao `NavBackStackEntry` do Compose. O CLI precisa criar, guardar e destruir VMs por conta própria.

**No spike:** `ViewModelStore` por entrada, `ViewModelProvider.create(store, factory)` e `store.clear()` no pop. Isso exercita `viewModelScope` e o cancelamento corretos (`Session.provide`, `Session.pop`).

**Mitigação:** o core cria o VM ao fazer `push` (via `ReflexNodeFactory` contribuído por feature), e a UI recebe o VM da `NavEntry`. Some o `koinViewModel()` das telas.

### D-04: VMs leem a rota via `SavedStateHandle.toRoute()` 🟡 🧪

**Evidência:**
- `DeepLinkDetailsViewModel.kt:76`
- `FolderDetailsViewModel.kt:47`
- `LinkDeepLinkForFolderViewModel.kt:60`
- `AddFolderViewModel` (recebe `SavedStateHandle`)

**Impacto:** o VM depende de `androidx.navigation` (API de UI) e do formato interno com que o NavHost serializa argumentos.

**No spike:** `SavedStateHandle(mapOf("id" to …, "showFolder" to …))` emula o NavHost. Funciona, mas é frágil.

**Mitigação:** rota por construtor (`parametersOf(route)`). Se precisar sobreviver a process death, o `SavedStateHandle` fica para estado de rascunho, não para argumentos.

### D-05: VMs expõem `navigate()` público via `AppNavigator by` 🟡 🔍

**Evidência:** `DeepLinkDetailsViewModel`, `SettingsViewModel`, `ImportViewModel` e `ExportViewModel` declaram `: ViewModel(), AppNavigator by appNavigator`. Também há `HomeAction.Navigate(route: AppRoute)`, uma ação genérica que aceita qualquer rota.

**Impacto:** a tela navega sem passar por uma action nomeada. O CLI não vê essa saída em `actions`, e um agente pode mandar qualquer rota a partir de qualquer tela. Fere *"if a user can do it, it's in actions"* e *"actions carry no logic"*.

**Mitigação:** actions específicas (`OpenDetails(id)`, `OpenSettings`, `Back`). Remover a delegação. O `back` passa a ser emprestado pelo container (D-01).

---

## Contrato de ViewModel

### D-06: Tipos de UI dentro do estado ou do VM 🟠 🔍

**Evidência:**
- `HomeViewModel.kt:20-21` e `LinkDeepLinkForFolderViewModel.kt:27` importam `DeepLinkInputState` e `MAX_FOLDER_PREVIEW_ICONS` de `:feature:deeplink:ui-component` (módulo com Compose).
- `DeepLinkDetailsUiState.kt:3` importa `androidx.compose.runtime.Immutable`.
- `ImportViewModel.kt:5,28`: `fun import(platformFile: MPFile<Any>)`, tipo do file picker Compose (`mpfilepicker`).

**Impacto:** impede tirar Compose do `impl` (F4). O `MPFile` também impede o CLI de chamar import sem a biblioteca de UI.

**Mitigação:**
- `DeepLinkInputState` e a constante vão para `:feature:deeplink:api`.
- `@Immutable` sai: a estabilidade vem de `kotlinx.collections.immutable` mais o `stability_config` do compiler.
- `ImportAction.FileChosen(path: String)`: a UI resolve o `MPFile` em path antes de `send`.

### D-07: 8 de 12 VMs sem a forma `state` + `send` 🟠 🔍

**Evidência (superfície pública):**
- `AddFolderViewModel`: `onNameChanged`, `onDescriptionChanged`, `add`
- `SettingsViewModel`: `messages`, `isPurchaseAvailable`, `navigateToStore`, `navigateToGithub`
- `ProductsViewModel`: `products`, `purchase(Product)`
- `AppThemeViewModel`: `appTheme`, `update`
- `SuggestionsOptionViewModel`: `enabled`, `update`
- `DeleteDataViewModel`: `delete`
- `ImportViewModel`: `import`
- `ExportViewModel`: `preview`, `export`, `requestPermission`

Só Home, DeepLinkDetails, FolderDetails e LinkDeepLinkForFolder têm `uiState` + `onAction(sealed)`.

**Impacto:** sem forma única não há nó de introspecção genérico. Cada tela exigiria adaptador manual (o spike fez dois à mão).

**Mitigação:** interface `ReflexViewModel<S, A>` (estudo §6.2). As telas de settings são triviais e são as primeiras a migrar. Regra Konsist: VM público só expõe `state` e `send`.

### D-08: Ação lê estado derivado → bug B1 🔴 🧪

**Evidência:** `HomeViewModel.kt:153`, `val link = uiState.value.deepLinkInputState.text`. `uiState` é `combine(searchInput, deepLinkInputState, enrichedDataStream, showOnboarding).stateIn(...)` (`:92-110`), recalculado de forma assíncrona depois de `launchInput.update`.

**Bug:** `OnInputChanged("myapp://race")` seguido de `LaunchInputDeepLink` no mesmo turno do dispatcher lança `""` e mostra "No app found to handle this deep link: " com o link vazio. **Reproduzido em 69 de 70 execuções** (jornada `BUG: launch right after typing`).

**Por que a UI esconde:** entre digitar e tocar em "Launch" sempre há frames de recomposição. Um agente, um teste ou um "colar e lançar" programático não têm esse intervalo.

**Mitigação:**
- Imediata (F1): ler `launchInput.value`.
- Estrutural (F2): `ReflexStore` com estado único mutado em `reduce`, de modo que a ação lê o estado que o `reduce` anterior acabou de escrever.
- Teste de regressão: a própria jornada do spike.

### D-09: `initialValue` fictício → bug B2 e `ls` mentiroso 🔴 🧪

**Evidência:**
- `DeepLinkDetailsViewModel.kt:82`, `deepLink … stateIn(initialValue = DeepLink.empty)`. Ações usam `deepLink.value.copy(...)` (ex.: `toggleFavorite`, `:248-252`).
- `HomeViewModel.kt:109`, `initialValue = HomeUiState()` com `showOnboarding = false`, enquanto o DataStore diz `true` (`PreferencesDataSource.kt:41`).

**Bug B2:** abrir Details e mandar `ToggleFavorite` antes do carregamento faz `upsert` de `DeepLink(id="", link="", isFavorite=true)`. O registro fantasma aparece em Histórico e Favoritos. **Reproduzido em 41/41** (jornada `BUG: action on details before it loads`). Materializa o F12 de `2026-09-19-architecture-review.md`.

**`ls` mentiroso:** no REPL, o primeiro `ls` mostra `showOnboarding:false` e o segundo `true`. O agente toma decisões com um estado que o app nunca quis mostrar.

**Mitigação:**
- Estados `Loading` e `NotFound` explícitos, sem actions de edição enquanto `Loading`.
- Nada de entidade "vazia" como placeholder.
- O `wait`/`precondition` do CLI passa a esperar `state.$type != "Loading"`.

### D-10: Estado visível guardado no Compose 🟠 🔍

**Evidência:**
- Aba do Home: `rememberPagerState` (`HomeScreen.kt:48-54`). O VM só recebe `TabSelected` para analytics e não sabe a aba atual.
- Diálogo de apagar pasta: `showDeleteDialog` (`FolderDetailsScreen.kt:59`).
- Confirmação de apagar deeplink: `showDeleteConfirmation` (`DeepLinkDetailsBottomSheet.kt:47`).
- Tipo de export: `selectedExportType` (`ExportScreen.kt:46`).
- Picker aberto e tipo de import: `showFilePicker`, `selectedType` (`ImportScreen.kt:53-54`).

**Impacto:** *"If a user can see it, it's in state."* O CLI não vê a aba nem o diálogo, então não consegue reproduzir "apagar com confirmação".

**Mitigação:** cada item vira campo no estado mais uma action (`SelectTab`, `RequestDelete`/`ConfirmDelete`/`CancelDelete`, `SelectExportType`…). Estado puramente visual (scroll, `HazeState`, animação) continua no Compose.

### D-11: Eventos one-shot 🟠 🔍

**Evidência:**
- `DeepLinkDetailsViewModel.messages` e `SettingsViewModel.messages` (`Channel<String>`).
- `SnackBarDispatcher` global (`core/ui-event`) usado por `ImportViewModel`, `ExportViewModel` e `ProductsViewModel`. `App.kt` coleta e mostra.

**Impacto:** o resultado de uma action ("Link copied", "DeepLinks imported successfully", "Thank you for your support!") é invisível para `ls`. Um teste de comportamento não consegue afirmar o feedback.

**Mitigação:** mensagens locais viram `state.message` mais `DismissMessage`. O snackbar global vira estado do **nó raiz** (`App`), que o `ls` mostra junto com o nó focado.

### D-12: Actions carregam objetos de domínio inteiros 🟡 🧪

**Evidência:** `HomeAction.LaunchDeepLink(deepLink: DeepLink)`, `ToggleFavorite(deepLink: DeepLink)`, `OnSuggestionClicked(suggestion: Suggestion)`, `Navigate(route: AppRoute)` (`HomeAction.kt`) e `LaunchAction.ToggleFolder(folder: Folder)` / `EditAction.ToggleFolder(folder: Folder)`.

**Impacto:**
- Pelo CLI, o agente teria que serializar a entidade inteira e poderia mandar uma versão adulterada ou desatualizada (os dados vêm do cliente, não do estado).
- O schema gerado fica enorme.

**No spike:** os nós aceitam `{"id": …}` e resolvem o objeto a partir do estado (`Session.homeNode`, função `item`).

**Mitigação:** actions referenciam por ID (`ToggleFavorite(deepLinkId)`, `ToggleFolder(folderId)`). O VM resolve a partir do próprio estado ou do repositório.

---

## Plataforma, fixtures e determinismo

### D-13: `GetDeepLinkFromClipboard` sem interface quebra headless 🔴 🧪

**Evidência:** `feature/deeplink/impl/src/jvmMain/.../GetDeepLinkFromClipboard.kt:11`, `private val clipboard = Toolkit.getDefaultToolkit().systemClipboard` **no construtor**. É `internal expect/actual class`, sem interface. É injetada em `GetAutoSuggestionLinksImpl`, que é injetado em `HomeViewModel`.

**No spike:** `java.awt.HeadlessException` derruba a criação do `HomeViewModel`. Sem `headless`, o CLI leria o clipboard real do desenvolvedor (I/O não determinístico). O contorno usou `Unsafe.allocateInstance` mais troca do campo por um `Clipboard` local (`Fixtures.installClipboard`). Depois disso, a jornada de sugestão de clipboard passou, o que mostra que o comportamento é testável quando há seam.

**Mitigação:** `interface ClipboardReader` no `api` (ou `:core:platform`), com `actual` por plataforma e fixture no CLI. Acesso preguiçoso, nunca no construtor.

### D-14: `DriverFactory` `internal`, DB e DataStore em disco real 🟠 🧪

**Evidência:**
- `core/database/.../DriverFactory.kt:5`, `internal interface DriverFactory`.
- `JvmDriverFactory` grava em `JvmAppDataDirectory`.
- `core/preferences/src/jvmMain/.../DataStore.jvm.kt` grava em `datastore/user.preferences_pb` no diretório do app.

**Impacto:** rodar o CLI com os módulos de produção **sujaria os dados reais do app desktop do desenvolvedor**.

**No spike:** sobrescreve `DeepLinkLauncherDatabase` inteiro, replicando `Deeplink.Adapter` e `localDateTimeAdapter`, e `DataStore<Preferences>` com diretório temporário.

**Mitigação:** `:core:database:testing` (driver `JdbcSqliteDriver.IN_MEMORY` público) e `:core:preferences:testing`. O adapter não é duplicado.

### D-15: Lógica de negócio dentro de `actual` 🟠 🧪

**Evidência:** `LaunchDeepLinkImpl.android.kt:20`, `.ios.kt:33` e `.jvm.kt:63` repetem `repository.upsertDeepLink(deepLink.copy(lastLaunchedAt = currentLocalDateTime))`. Na JVM, o alvo `Desktop` chama `java.awt.Desktop.browse` (`.jvm.kt`, `launchDesktop`). Corresponde ao F7 do review de setembro.

**Impacto:** se a fixture substituir `LaunchDeepLink`, o teste deixa de cobrir o upsert de histórico. Se não substituir, precisa de fixture **abaixo**, e cada plataforma tem uma borda diferente.

**No spike:** fixture no `DeviceBridge` (com `Process` fake) e no `DeepLinkTargetStateManager` (alvo sempre `Device`). A `LaunchDeepLinkImpl.jvm` real roda. Funciona só na JVM.

**Mitigação:** `LaunchDeepLink` em `commonMain` (política de histórico e resultado) chama uma porta `UrlOpener` por plataforma (Intent, `UIApplication.open`, adb/xcrun/Desktop). O CLI fixa só o `UrlOpener`.

### D-16: Bordas ainda sem porta ou fixture 🟠 🔍

| Borda | Onde | Situação |
|---|---|---|
| Share / Pin / Shortcuts | `ShareDeepLink`, `PinDeepLinkToHomeScreen`, `AddDeepLinkToShortcuts` (interfaces no `api`) | ✅ interfaces existem, faltam fixtures gravadoras |
| Handlers e ícone | `GetDeepLinkHandlers/Info/Icon` | ⚠️ na JVM retornam vazio/`Unavailable`. A lógica de "escolher app alvo" (Android) não é exercitável sem fixture com handlers |
| Arquivos | `core:file` (`GetFileRealPath`, `SaveFile`, `ShareFile`) e o picker (`MPFile`, D-06) | ❌ precisa de portas e fixture com FS temporário |
| Compras | `PurchaseApi` (RevenueCat no Android, noOp em JVM/iOS) | ⚠️ `ProductsViewModel` só é testável com um fake que devolva produtos e resultados (incluindo `userCancelled`) |
| Analytics | `AnalyticsTracker` (Firebase no Android, noOp no resto) | ✅ o spike já usa um gravador, e as jornadas afirmam `deeplink_created` |
| Rede | Nenhuma chamada HTTP no app (verificado por grep) | ✅ o guard de rede é só rede de segurança |

**Mitigação:** `:library:*:testing` e `:core:file:testing`, com fixtures fail-by-default. O comando `fixture` do CLI semeia as respostas.

### D-17: Relógio e UUID globais 🟡 🧪

**Evidência:** `core/date/.../CurrentTime.kt:7` (`val currentLocalDateTime`, top-level), `Uuid.random()` em `HomeViewModel.launchDeepLink` e em `DeepLinkTarget.Desktop.id`.

**Impacto:** estado com timestamps e IDs diferentes a cada execução, o que impede snapshot de `ls`. Duas inserções no mesmo milissegundo também deixam a ordenação por `lastLaunchedAt` instável. O spike contornou lendo o ID do estado em vez de prevê-lo.

**Mitigação:** `Clock` e `IdGenerator` injetados (kotlinx-datetime `Clock`, fixture com tempo fixo e incremento manual).

### D-18: `DeepLinkTargetStateManager` só existe na JVM 🟡 🧪

**Evidência:** `feature/deeplink/api/src/jvmMain/.../DeepLinkTargetStateManager.kt` e `DeepLinkTarget.kt` (sealed `Desktop` | `Device`). `DeepLinkTargetsDropdownManager` está em `home/impl/src/jvmMain`.

**Impacto:** o "core" desktop tem um conceito (alvo de lançamento) que o mobile não tem. Uma jornada que troque o alvo só existe na JVM e diverge por plataforma.

**Mitigação:** aceitar a divergência (é uma feature do desktop) e expor o seletor de alvo como nó/actions próprios só no desktop. As fixtures do CLI fixam `Device` por padrão (como no spike).

---

## Infraestrutura do harness

### D-19: `Dispatchers.Main` ausente headless, dispatchers fixos 🟠 🧪

**Evidência:** `core/coroutines/.../AppCoroutineScope.kt:9` (`SupervisorJob() + Dispatchers.Main`), `viewModelScope` (Main.immediate) e 6 usos de `Dispatchers.IO/Default` em `feature/*/impl/src/commonMain`.

**No spike:** `--no-main` derruba com "Module with the Main dispatcher is missing". O harness instala `Dispatchers.setMain(newSingleThreadContext("reflex-main"))` e executa toda interação com o VM nessa thread. O spike também revelou um deadlock fácil de cometer: `runBlocking` aninhado na thread Main. A solução é tornar a função `onMain` reentrante.

**Mitigação:** `CoroutineDispatchers` injetado (main, io, default). O CLI usa uma única thread Main. Dispatchers de I/O podem continuar reais (SQLite in-memory é rápido).

### D-20: `stateIn(WhileSubscribed)` congela sem coletor 🟠 🧪

**Evidência:** 11 usos de `SharingStarted.WhileSubscribed` em 8 VMs (Home, DeepLinkDetails ×3, FolderDetails, LinkDeepLinkForFolder ×2, AddFolder, AppTheme, SuggestionsOption, Products).

**No spike:** `--no-collect` mostra o texto `''` 500 ms depois de `OnInputChanged("myapp://stale")`. `uiState.value` nunca sai do `initialValue` porque ninguém coleta.

**Mitigação:**
- Harness (F1): a sessão mantém um coletor por entrada da pilha, ligado ao `ViewModelStore` e cancelado no pop (feito no spike, `Session.keepHot`).
- Contrato (F2): no `ReflexStore`, o estado é `MutableStateFlow` fonte da verdade, e não há upstream frio para "esquentar".

### D-21: Raiz de composição global e acoplada à UI 🟠 🧪

**Evidência:** `shared/.../AppInitializer.kt:33` (`startKoin` global), `:58` (`ComposeStabilityAnalyzer.setLogger`, que é runtime Compose) e `purchaseApi.init()` mais `AppOpen` no init. Além disso, a lista de módulos Koin fica num `object` dentro de `:shared` (módulo Compose).

**Impacto:** o CLI não pode reusar `AppInitializer`. O `startKoin` global também impede sessões isoladas em paralelo (uma por teste).

**No spike:** `koinApplication { allowOverride(true); modules(...prod..., fixtures.module) }` isolado por sessão. Funciona, mas duplica a lista de módulos.

**Mitigação:** `:app:core` expõe `appModules(platform)` como lista pura, sem Compose. O `:shared` e o CLI montam o Koin a partir dela. Inicializações com efeito (purchase, analytics `AppOpen`, stability logger) ficam no shell de UI.

### D-22: `internal` impede introspecção fora do `impl` 🟠 🧪

**Evidência:** `DeepLinkDetailsViewModel`, `FolderDetailsViewModel`, `LinkDeepLinkForFolderViewModel`, `AddFolderViewModel` e todas as `DeepLinkDetailsAction` são `internal` em `:feature:deeplink:impl` (com `explicitApi()`).

**No spike:** o nó do Details foi montado por **reflexão Java** (`Class.forName`, `getMethod("onAction", …)`, `INSTANCE` dos `data object`). Isso funciona porque `internal` é `public` no bytecode, mas é inaceitável como solução.

**Mitigação:** o nó de introspecção vive **dentro do `impl`** e é contribuído por DI (`ReflexNodeFactory`, como `NavigationGraph`). Com o split da F4, VM, State e Action viram `public` (contrato de tela), e serviços e repositórios continuam `internal`.

### D-23: Guard na JVM depende de `SecurityManager` 🟡 🧪

**Evidência:** a Shopify bloqueia HTTP no processo e falha mesmo se a exceção for engolida. Na JVM, o único gancho global para `exec` e `connect` é o `SecurityManager`, depreciado para remoção pelo JEP 411 (JDK 17) e permanentemente desabilitado pelo JEP 486 (JDK 24). O toolchain atual é 17 (`jvmToolchain(17)`).

**No spike:** o `Guard.install()` com `-Djava.security.manager=allow` registrou `process exec: adb` de um `ProcessBuilder` dentro de `runCatching`, a mesma semântica do artigo.

**Mitigação:** guard em três camadas.
1. Toda porta tem fixture fail-by-default (independe de JDK).
2. `SecurityManager` enquanto o toolchain for menor que 24.
3. Regra estática (Konsist) proibindo `java.net.*`, `ProcessBuilder`, `Runtime.exec`, `java.awt.Desktop` e `Toolkit` fora de adaptadores anotados.

### D-24: Custo de invocação via Gradle 🟡 🧪

**Evidência:** `./gradlew :tools:reflex-spike:runSpike --repl` com um único `ls` leva **~3,1 s** com o daemon quente, contra ~270 ms de cold start da sessão e 17–40 ms por jornada dentro do processo.

**Mitigação:** `installDist` (binário `build/install/reflex-cli/bin/reflex-cli`) mais **sessão persistente** (o agente abre um processo e conversa via stdin/stdout). A skill do agente ensina isso.

### D-25: Split `impl`/`ui` e convention plugins 🟠 🔍

**Evidência:** todo `feature/*/impl/build.gradle.kts` aplica `deeplinkLauncher.composeMultiplatform` (Compose runtime, foundation, material3, resources, lifecycle-viewmodel-compose) e alguns `stability.analyzer`. VMs e telas dividem o pacote `ui/`.

**Impacto:** sem o split, "core sem UI" é convenção, não garantia. O CLI carrega jars do Compose (inofensivo em runtime, como o spike mostrou, mas permite regressão silenciosa).

**Mitigação:**
- Convention plugins `deeplinkLauncher.feature.impl` (KMP sem compose, mais `lifecycle-viewmodel` e serialization) e `deeplinkLauncher.feature.ui` (compose).
- Mover `ui/<screen>/<Screen>.kt`, `component/` e `*NavigationGraph` para `:ui`.
- Teste de build: o classpath de `:tools:reflex-cli` não contém `org.jetbrains.compose*`.
- Fazer por último (F4), quando os VMs já estiverem limpos (D-06, D-07).

---

## Testes e agentes

### D-26: Debounce e tempo real nas jornadas 🟡 🧪

**Evidência:** `CoroutineDebouncer` (300 ms) em `DeepLinkDetailsViewModel.updateLink/Name/Description`.

**No spike:** a jornada de edição leva ~335 ms (p50), quase todo o tempo em `delay(300)`. O polling é wall-clock, então `TestDispatcher` com tempo virtual não se aplica sem mudar o modelo.

**Mitigação:** aceitar (custo pequeno) ou injetar a duração do debounce, com 0 nas fixtures. Atenção: debounce em VM também perde edição se o VM for limpo antes de 300 ms (F12). Um teste de comportamento "editar e voltar rápido" pega isso.

### D-27: Bridge para o app real 🟠 🔍

**Contexto:** o artigo usa "a tiny socket server (compiled out in release builds)" para o mesmo protocolo dirigir o app com UI.

**Desafios:**
- Depende de D-01/D-02: hoje a UI consome o `Channel` de navegação, e um segundo consumidor quebraria a navegação.
- Compile-out por plataforma: `androidDebug` source set (já existe para previews), flag de sistema no desktop e `#if DEBUG` no `iosApp` (o core é KMP, então o socket fica em `jvmMain`/`androidDebug` e `iosMain` com `posix`/`NWListener`).
- Segurança: o socket só pode ouvir em localhost e nunca em release. É preciso um teste que verifique a ausência da classe no APK release (R8 mapping ou dex check).

**Mitigação:** F5, depois da F3. Começar pelo desktop (JVM, mais simples) e pelo Android debug via `adb forward`.

### D-28: `actual` de Android/iOS ficam fora do CLI 🟡 🔍

**Contexto:** o CLI roda na JVM, então `androidMain` (Intent, PackageManager, ShortcutManager) e `iosMain` (`UIApplication.openURL`, `ValidateDeepLinkImpl.ios`) nunca executam nele.

**Mitigação:** manter as `actual` finas (D-15) e cobri-las com a camada fina do troféu, o Maestro (`maestro/flow.yaml`) por plataforma. É exatamente a divisão do artigo: o CLI cobre a lógica e a integração cobre a borda.

### D-29: CI não roda testes hoje 🟠 🔍

**Evidência:** F13 em `2026-09-19-architecture-review.md`. Os testes existentes (`core/platform/src/jvmTest`, `library/device-bridge/impl/src/test`) não estão no pipeline.

**Mitigação:** F1 inclui um job `./gradlew :tools:reflex-behavior:jvmTest` (mais os testes existentes) em todo PR. Sem isso, o Reflex vira ferramenta local e perde o papel de "trophy" do artigo.
