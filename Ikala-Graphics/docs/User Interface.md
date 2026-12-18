# User interface

How to build tool and game UI with Ikala-Graphics. Why it is built this way is in
[Retained UI](design/Retained%20UI.md), [Preview Views](design/Preview%20Views.md) and
[Graph Editor](design/Graph%20Editor.md).

## Immediate mode UI (IkGui)

`IkGui` is a Java port of [Dear ImGui](https://github.com/ocornut/imgui) (Omar Cornut, MIT), with
its API and behavior: windows, docking, tables, menus, popups, drag and drop, text input, plots and
the rest, plus `IkGuiDemo`. It draws through its own Vulkan stage with signed distance field
shapes and bindless textures. Use it for tools and debug views:

```java
public class MyWindow extends GuiWindow {
    public MyWindow() { super("My Window", 0); }

    @Override
    public void draw(int width, int height) {
        IkGui.begin(title, windowOpen, windowFlags);
        IkGui.text("Hello");
        IkGui.end();
    }
}

WindowManager windows = GraphicsManager.getWindowManager();
windows.addWindow(context, "my-window", new MyWindow());
windows.show("my-window"); // windows start hidden
```

Its behavior is checked against a port of the
[Dear ImGui test suite](https://github.com/ocornut/imgui_test_engine) (MIT); the test engine
itself isn't copied. Which upstream commits the port matches, and how to bring later ones over, is in
[IkGui Port](design/IkGui%20Port.md).

## Retained mode UI

Game UI is a tree of nodes on `Surface`s, laid out by a flexbox-style engine (rows, columns, grids,
overlays, scrolling, sizes that fit, grow or take a share) and drawn through IkGui. A UI can be
built three ways, all making the same nodes:

- **Java**, through `context.ui().surface(id)` and node builders.
- **YAML specs** (`context.ui().loadSpec(path)` then `open(spec, bindings)`): templates with
  parameters, imports, `{name}` bindings to live values, `@KEY` translations and `$token` theme
  references.
- **IkalaScript**, through `context.ui().scripts()`, for flat event scripts with `file#label` entry
  points.

Tools can show small scenes through preview views: `context.previews().create(width, height)` gives a
`PreviewView` with its own `Scene` (camera, lights, sky, exposure), models placed with `place`, and a texture
for `IkGui.image` or the retained `Image` node. The renderer draws one preview a frame on frames without the
world, after `requestFrames()`, and `capture(path)` saves one to PNG. Lights, debug shapes, level of detail
worlds and particles can be given to one preview, and a preview can show a g-buffer view or be supersampled.
See [Preview Views](design/Preview%20Views.md).

Node graphs are edited with `ui.graph.GraphEditor`: the caller registers node types and pin types
(`NodeTypes`, `PinTypes`) and the editor draws the graph on a `Canvas`, links pins by type (through a
conversion node where one is registered), selects, moves, copies, pastes and deletes, and undoes every
edit through `GraphHistory`. Reroutes, named reroutes, comment frames, collapsing, hidden pins,
comments, aligning, finding and a minimap come with the editor. `GraphFile` reads and writes graphs
as diff-friendly YAML. See [Graph Editor](design/Graph%20Editor.md).

Tools use `Panel`s (`context.ui().panel(id, title)`, or `panel:` in place of `surface:` in a spec):
titled windows the user moves, resizes, docks and drags out of the main window, with the layout saved
in `gui.ini`. A `DockSpace` node (`type: dock-space` in specs) holds them, starting from a `DockLayout`
of splits and a center, and goes back to it on `resetLayout()`. Panels added to a layout later dock
where it says, even in a saved layout, and `bringToFront()` picks a panel's tab. Any node that
submits an item can have a tooltip, a context menu, a drag source and a drop target.

Themes (`loadTheme`, `useTheme`, `addStyles`) give tokens, variants and per-type defaults with
hovered, held, focused, selected and disabled states. Plugins add tools to the editor's menu with
`registerTool`. The `ui.automation` package drives UIs with real input from tests, finding nodes
by selectors. Nodes that draw things which aren't nodes, like a graph editor's pins and links, name
points with `points(...)` for steps to move, click and drag at; steps can also hold keys and read
tooltips.

A plugin's drawing that throws, such as an `Immediate` node's content, a `GuiWindow` or the
toolbar, doesn't end the frame or the editor: IkGui is unwound to where it was, the error is logged
once with the plugin's name, and what threw stops drawing (a surface or window is hidden until its
plugin shows it again, a toolbar is removed). Actions fired from the UI and posted changes were
already run this way.
