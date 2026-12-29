package com.ikalagaming.converter.workbench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

/** Tests for what {@link UnsavedEdits} drops when an open replaces a file with edits. */
class UnsavedEditsTest {

    /** The workbench, whose editors are mocks. */
    private Workbench workbench;

    /** What is tested. */
    private UnsavedEdits edits;

    /** The open that waits for an answer. */
    private Runnable open;

    /** Edit a graph and a texture graph's shared file. */
    @BeforeEach
    void setUp() {
        workbench = mock(Workbench.class, RETURNS_DEEP_STUBS);
        when(workbench.getGraphTool().getParameterPanel().unsavedSharedFiles())
                .thenReturn(List.of(Path.of("shared.yml")));
        edits = new UnsavedEdits(workbench);
        open = mock(Runnable.class);
    }

    /** Dropping a model graph's edits for another keeps the texture graphs' shared values. */
    @Test
    void droppingAModelGraphKeepsSharedValues() {
        when(workbench.getModelGraphTool().getHistory().isDirty()).thenReturn(true);
        when(workbench.getModelGraphTool().getFile()).thenReturn(Path.of("chair.modelgraph.yml"));
        edits.replacingModelGraph(open);
        assertEquals("chair.modelgraph.yml", edits.getReplacing());
        verify(open, never()).run();

        edits.answerReplacing(false);

        verify(open).run();
        assertNull(edits.getReplacing());
        verify(workbench.getGraphTool().getParameterPanel(), never()).forgetShared();
    }

    /** So does dropping a look's edits. */
    @Test
    void droppingALookKeepsSharedValues() {
        when(workbench.getLookEditor().isDirty()).thenReturn(true);
        when(workbench.getLookEditor().getFile()).thenReturn(Path.of("stone.yml"));
        edits.replacingLook(open);
        verify(open, never()).run();

        edits.answerReplacing(false);

        verify(open).run();
        verify(workbench.getGraphTool().getParameterPanel(), never()).forgetShared();
    }

    /** Dropping a texture graph's edits drops its shared files' too, as the question says. */
    @Test
    void droppingATextureGraphDropsSharedValues() {
        when(workbench.getGraphTool().getHistory().isDirty()).thenReturn(false);
        edits.replacingGraph(open);
        verify(open, never()).run();

        edits.answerReplacing(false);

        verify(open).run();
        verify(workbench.getGraphTool().getParameterPanel()).forgetShared();
    }
}
