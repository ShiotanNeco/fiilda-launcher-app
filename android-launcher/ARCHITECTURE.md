# FiiLDA launcher source ownership

`MainActivity.kt` is the Android entry point. It owns window setup, lifecycle registration,
platform widget binding/configuration results, pending widget markers, and the launcher callback
bridge. Compose state and interaction callbacks remain owned by `FiiLDALauncher` in
`LauncherRoot.kt`, so the refactor does not introduce a second source of truth.

MainActivity publishes two refresh tokens. `lifecycleRefreshToken` advances on every resume and
on package/shortcut callbacks; it drives cheap rechecks (notification/media access, search
permissions, shortcut queries). `appCatalogRefreshToken` advances only on package changes and app
launch failures, profile broadcasts, and a resume-time check that the profile set changed; it drives the full app catalog query and widget descriptor revalidation. The
LauncherApps callback stays registered for the Activity lifetime so changes made while the
launcher is stopped still advance the catalog token.

The app catalog includes associated profiles exposed by `LauncherApps`. Personal app IDs remain
`package/activity`; other profiles use `package@userSerial/activity`, where UserManager's serial
survives restarts and is not reused when a profile is recreated. Home items, folders, shortcuts,
and drawer keys share this identity. Cross-profile icons use the system badge, and app launches,
shortcut queries/launches, and app info target the entry's UserHandle. An unavailable or locked
profile does not discard stored favorites; a deleted profile (its serial no longer resolves) does. Uninstall actions for other profiles go through their
app info screen so a package-delete intent cannot remove the personal copy.

Optional automatic Home additions use the catalog's package first-install time and the time
the user enabled the setting (zero means off). `AutoAddInstalledApps.kt` selects installations
since that opt-in, and `LauncherRoot` appends their launcher entries to page 1. Handled
installations are keyed by package/profile and install time, and commit atomically with the
favorites and layout. Updates, renamed activities, repeated queries, and profile unlocks do not
re-add a manually removed tile. A cold start also catches installations made while the launcher
process was absent; ordinary resumes do not add a catalog query or write.

| File | Responsibility |
| --- | --- |
| `MainActivity.kt` | Activity lifecycle, edge-to-edge setup, LauncherApps/AppWidgetHost integration |
| `LauncherModels.kt` | Shared posture, home item, grid size, built-in widget, and home projection models |
| `LauncherRoot.kt` | Compose state coordinator and navigation projection |
| `HomeSurface.kt` | Home pages, canvas, board layout, and drag/reorder gestures |
| `HomeFloat.kt` | Shared tile springs for vertical lists and the horizontal Home canvas; spread follows the scroll axis, and reduced motion disables it |
| `HomeWidgets.kt` | Widget tile dispatch plus photo, media, pinned shortcut, and external widget tiles |
| `AppDrawer.kt` | App grid/tile rendering, shortcut projections, and drawer search |
| `AppLabelVisibility.kt` | Default app label visibility and per-activity, per-profile overrides observed by FiiLDATheme |
| `FolderExpansionSupport.kt` | Closed folder tile, launch sheet and app grids shared with the folder menu |
| `TileImages.kt` | Bounded image decoding for web links and app-private folder covers |
| `LauncherDialogs.kt` | Home action sheets and built-in/provider widget picker dialogs |
| `LauncherSharedUi.kt` | Header, context bar (tab capsule, page dots, search button), tile primitives, icon mapping, and display helpers |
| `FiiLDALogoIcon.kt` | The FiiLDA tile logo drawn as the Apps icon, with its bottom-left wave animation |
| `LauncherThemeSurface.kt` | Palette accessors and the root theme boundary |
| `SystemTheme.kt` | Persisted light/dark theme choices and system-mode theme resolution |
| `ThemeRotation.kt` | Timed theme rotation and alarm scheduling |
| `LauncherGlass.kt` | Stable glass host, wallpaper backdrop, surface/contributor adapters, and accessibility appearance |
| `GlassWallpaper.kt` | App-private wallpaper import/store/controller, stable photo-picker registration, and settings preview |
| `LauncherPersistence.kt` | SharedPreferences keys, migrations, ordering, serialization, and atomic writes |
| `FavoriteRetention.kt` | Startup favorite reconciliation: missing apps are kept unless their package is confirmed uninstalled; unambiguous activity renames are followed |
| `LauncherWidgetSupport.kt` | Provider metadata, picker models, previews, descriptor validation, and widget helpers |
| `BuiltInWidgetTiles.kt` | Built-in widget rendering (all except media/photo) and the per-theme widget design language |
| `BatterySupport.kt` | Live battery status from the sticky broadcast and its labels |
| `ClockSupport.kt` | Next alarm lookup and clock/calendar label helpers |
| `StarterApps.kt` | Fresh-install Home apps chosen from the device's default apps |
| `OnboardingTutorial.kt` | First-run swipe tutorial, its fresh-install decision, and the replay hook for Settings |
| `UiLanguage.kt` | Japanese/English selection (`tr`) and localized date and weekday labels |
| `WeatherSupport.kt` | Open-Meteo forecast fetch/parse, coarse location, process-wide weather repository and cache |
| `AgendaSupport.kt` | Today's calendar instances query, agenda filtering, and calendar intents |
| `GlancePermission.kt` | Runtime permission state/request for built-in weather and agenda tiles |
| `LauncherWidgetHost.kt` | AppWidgetHostView touch negotiation and provider drag handoff |

The coordinator boundary is explicit: the root coordinator projects state into the
home, drawer, and dialog surfaces; those surfaces report events through callbacks. Persistence and
platform support remain pure/shared helpers where possible. Existing Compose `remember`,
`rememberSaveable`, `LaunchedEffect`, `DisposableEffect`, and callback keys stay in their original
coordinator or surface bodies.

The `:glass` library owns GPU backdrop recording, clipped optical regions, API-specific effects,
and the pre-glass foreground scene. It does not own launcher navigation, input, or persistence.
`LauncherGlassHost` retains one content call site across theme changes. Tiles sample the fixed
wallpaper; the floating navigation and fixed drawer search surfaces additionally sample registered sharp foreground
layers, without capturing other glass effects or duplicating interactive Composables. Foreground
contributors are registered only while a foreground-sampling control is visible. Scene consumers
observe shared scroll/transition signals in their draw scope; contributors do not launch per-tile
motion observers. Contributor ordering and wallpaper bitmap shaders are cached between draws.
Launcher contributors skip recording and child drawing when their placed bounds are completely
clipped by ancestors. The check lives inside the contributor because Compose also refreshes dirty
child layers independently of root drawing. Geometry signals restore drawing as soon as content
enters the clip; composition, placement, live state and input handlers stay mounted.
Wide Home and
hidden surfaces keep their optical wallpaper sampling without allocating foreground capture
layers or observing the scene's scroll/transition signal. Wide glass navigation retains the
centered fade/scale reveal without a second, full-screen blur of the already filtered tiles;
opaque themes keep their existing reveal blur. Native View/SurfaceView content can register a
fallback color instead of claiming a captured image.

Wallpaper settings belong to a controller remembered at the `FiiLDATheme` boundary, where the
photo picker remains registered even while Settings is closed. Its private files and preferences
are independent of photo widgets and search-document URI ownership.

`LauncherRoot` owns the folder cover picker and its pending target. The folder record stores
label visibility and an optional cover ID. A covered tile omits the member grid and all direct
launch targets even if decoding fails. The image picker grants access only for importing a
scaled private copy. JSON backups include that image and use fresh private IDs on restore.
Opening a folder shows its title and apps. Individual apps retain their own long-press actions.
In Glass themes, the grid scrolls under the fixed header. Only the overlapping strip replays
the grid through the host's glass style. The header and the sheet's wallpaper stay out of
that recording. Opaque themes and accessibility fallbacks reserve the header outside the grid.
The Home folder's long-press menu owns all folder settings, adding apps, reordering, moving apps
to Home and confirmed ungrouping. These operations use the existing layout transactions.

`artifacts/MainActivity.before-organization-20260906.kt` is the pre-edit source snapshot used for
declaration and body comparison. The snapshot SHA-256 is
`1117468c98c865673a0fce33c8c162322269ef5a185c9b8af499b86ad92cba48`.

Home page count belongs to the canonical `HomeLayout` record (v5). It starts at two, may
grow, and retains at least one page. The v4/v3 records migrate with two pages. `HomePages`
is the derived narrow projection, including empty pages; its v3 codec also reads the old
v2 projection during migration. Page deletion reassigns items to the previous neighbor
(or the next for the first page), renumbers later owners, and retains both global orders,
widget records, folders, sizes, and URI grants. Page controls report events to `LauncherRoot`;
state changes only after an atomic layout save succeeds. The narrow Home tab cycles through
the current page count; returning from the drawer via the tab preserves the selected page.
A fresh launch and a system HOME intent select the user's main page. All page selectors
share a long-press drag preview. Dropping a page remaps narrow ownership, selection and
pending destinations by the same permutation, leaving both global orders intact.
Page removal and reordering save the remapped main page in the same preference transaction
as the layout. Backups carry that choice.

System theme choices are resolved at the stable `FiiLDATheme` boundary from Compose's current
night mode; system changes do not write preferences or replace `LauncherRoot`. System following
and timed rotation disable each other in the same preference commit. Disabling system following
keeps the currently displayed theme as the manual choice. Light/dark choices survive mode changes.

SettingsScreen owns the category destination and per-page saved scroll state. An open Glass page
keeps its controls when automatic theme changes select another theme. The app bar and
system Back both return from a category to the settings list, then from the list to the launcher.
Category changes keep the launcher theme boundary and search controller/picker registrations
mounted, so external picker results retain their existing owners. Settings icons are Google's
Material Symbols Outlined vectors; their Apache-2.0 license ships in the app's assets.

App icon/label scale state belongs to `FiiLDATheme`. `AppDisplaySizing` applies independent
multipliers to the current dp/sp baselines and caps icons to each tile's available bounds.
Label space is measured with the actual text and font metrics, including system font scaling
and fallback fonts, before fitting the icon.
`AppDisplaySizingSettings` owns a saveable preview draft; Apply commits both scales together
on IO before publishing the state. The accepted save completes even if the page closes.
HomeBoard publishes its measured cell size through `AppSizePreviewMetrics`; the
settings preview reuses `AppTile` at those dimensions and rejects measurements for another
posture. This preserves the height-based sideways Home layout and inner-screen
Home column counts, instead of sizing previews from the settings panel width.
One shared icon/label setting applies to Home and the drawer; Settings shows a single preview.
