package com.ikalagaming.graphics.gui.data;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** The state of the docking system. */
public class DockContext {
    /**
     * All dock nodes, by ID. Sorted by ID so iteration order is stable (e.g. when saving settings).
     */
    public final Map<Integer, DockNode> nodes;

    /** The nodes by ID, as {@link #nodes} holds them, for lookups that don't box the ID. */
    public final com.ikalagaming.graphics.gui.util.IdMap<DockNode> nodesByID =
            new com.ikalagaming.graphics.gui.util.IdMap<>();

    /** The nodes as a list, made again only after {@link #nodes} changes, or null. */
    private List<DockNode> nodeList;

    /**
     * The nodes as a list, in the map's order: a snapshot, so it can be walked while nodes are
     * added or removed, which make a new one. Made again only after a change, as it is asked for
     * every frame.
     *
     * @return The nodes.
     */
    public List<DockNode> nodeList() {
        List<DockNode> list = nodeList;
        if (list == null) {
            list = List.copyOf(nodes.values());
            nodeList = list;
        }
        return list;
    }

    /** Note that {@link #nodes} changed, so the next {@link #nodeList()} is made again. */
    public void nodesChanged() {
        nodeList = null;
    }

    /** Requests queued to be processed at the start of the next frame. */
    public final List<DockNodeRequest> requests;

    /** Settings for nodes, as loaded from or saved to the ini file. */
    public final List<DockNodeSettings> nodeSettings;

    public boolean wantFullRebuild;

    public DockContext() {
        nodes = new TreeMap<>(Integer::compareUnsigned);
        requests = new ArrayList<>();
        nodeSettings = new ArrayList<>();
        wantFullRebuild = false;
    }
}
