# IkGui port

`IkGui` is a Java port of [Dear ImGui](https://github.com/ocornut/imgui)'s docking branch, and the
`IkGuiSuite*Test` classes port the tests from
[imgui_test_engine](https://github.com/ocornut/imgui_test_engine)'s `imgui_test_suite`. Both follow
upstream, so this note says which upstream commits they match, how to bring later commits over, and
what is left out on purpose.

## Where the port is

| Upstream | Commit | Recorded in |
| --- | --- | --- |
| `ocornut/imgui`, branch `docking` (1.93.2 WIP, 19312) | `59cd7cafc206d694cc0564d440778af9940ab4be` | `IkGui.DEAR_IMGUI_COMMIT`, `IkGui.DEAR_IMGUI_VERSION`, `IkGui.DEAR_IMGUI_VERSION_NUM` |
| `ocornut/imgui_test_engine`, branch `main` | `b17993d806e77670f9db1ea9229f5b6971ef0ed8` | `IkGuiTestContext.IMGUI_TEST_ENGINE_COMMIT` |

Update these together with this table whenever a port lands, so the next port knows where to start.

## Bringing later upstream commits over

1. Fetch both upstream repositories and list what is new:
   `git log --oneline <IkGui.DEAR_IMGUI_COMMIT>..origin/docking -- imgui.cpp imgui.h imgui_internal.h imgui_widgets.cpp imgui_tables.cpp imgui_draw.cpp imgui_demo.cpp imstb_textedit.h`
   and `git log --oneline <IkGuiTestContext.IMGUI_TEST_ENGINE_COMMIT>..origin/main -- imgui_test_suite`.
2. Sort the library commits: behavior and API changes to port, and ones that don't apply (see below).
3. Where upstream reworked the same code several times, port the net result (`git diff <old>..<new> -- <file>`)
   rather than replaying each commit.
4. Port the new and amended suite tests, and fix existing tests that upstream changed for the same reason
   (renamed IDs, reordered handles).
5. Run the Graphics tests, then update the commits above.

Upstream's files map onto the Java classes by area: windows, resizing and decorations in `IkGuiImplWindows`,
tables in `IkGuiImplTables` and `IkGuiImplTableHeaders`, tab bars in `IkGuiImplTabs`, docking in
`IkGuiImplDocking`, viewports in `IkGuiImplViewports`, trees in `IkGuiImplTrees`, text editing in
`InputTextState`, the demo in `IkGuiDemo*`. `IkGui` only delegates; internal API that upstream keeps in
`imgui_internal.h` goes in `IkGuiInternal`.

## What is not ported, and why

- **The draw list and font atlas.** IkGui draws signed distance field shapes through its own Vulkan stage
  (`DrawList`, `FontAtlas`), so upstream changes to `ImDrawList` tessellation, primitive reservation, small-circle
  tricks and font loading heuristics have no counterpart. Changes that alter what a widget draws (shapes,
  sizes, colors) are ported in terms of our draw list. Suite tests that count how upstream merges draw
  commands (`table_draw_calls`, `table_draw_calls_2`) are skipped: our draw list adds one command per
  shape and never merges them.
- **Obsolete and deprecated API.** Names upstream keeps only for compatibility (renamed flags, old resize ID
  helpers like `GetWindowResizeCornerID`) are left out; IkGui only has the current names.
- **C and build details.** Compiler warnings, macros, `ImVec2` operator rules, debugger hints, backends and
  `stb` updates other than `stb_textedit` don't apply to Java.
- **The test engine.** Only the `imgui_test_suite` tests are ported (MIT). The engine itself has a
  different license and isn't copied or translated; `IkGuiTestContext` is a separate, simpler driver
  that gives the ported tests the calls they need. Tests stay close to upstream so later amendments can be
  applied line by line.
- **Things Java already handles differently**, for example input event queue internals, context hooks and
  string helpers. When an upstream fix is for a problem the Java code can't have, it is skipped.

Defaults stay upstream's, including style values and behavior, so the demo and the suite tests mean the
same thing in both.
