package com.ikalagaming.graphics.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

/** Checks that {@link DemoStateSnapshot} can restore all of the demo's static state. */
class DemoStateSnapshotTest {
    @Test
    void everyDemoStaticIsHandled() {
        assertEquals(
                Set.of(),
                DemoStateSnapshot.take().unhandled(),
                "Demo state the snapshot can't restore, so it would leak between tests");
    }

    @Test
    void restorePutsStateBackInPlace() {
        final DemoStateSnapshot snapshot = DemoStateSnapshot.take();
        final String[] names = IkGuiDemo.renameItems;
        final String firstName = names[0];
        final int selected = IkGuiDemo.renameSelected;
        final boolean configInfo = IkGuiDemo.aboutShowConfigInfo.get();
        final IkGuiDemoExamples.MyDocument first =
                IkGuiDemoExamples.documentsApp.documents.getFirst();
        final boolean firstOpen = first.open.get();
        final int documentCount = IkGuiDemoExamples.documentsApp.documents.size();
        try {
            names[0] = "Changed";
            IkGuiDemo.renameSelected = selected + 3;
            IkGuiDemo.aboutShowConfigInfo.set(!configInfo);
            first.open.set(!firstOpen);
            IkGuiDemoExamples.documentsApp.closeQueue.add(first);
            IkGuiDemoExamples.documentsApp.documents.removeFirst();
        } finally {
            snapshot.restore();
        }

        assertSame(names, IkGuiDemo.renameItems, "Final arrays keep their identity");
        assertEquals(firstName, names[0]);
        assertEquals(selected, IkGuiDemo.renameSelected);
        assertEquals(configInfo, IkGuiDemo.aboutShowConfigInfo.get());
        assertEquals(documentCount, IkGuiDemoExamples.documentsApp.documents.size());
        assertSame(first, IkGuiDemoExamples.documentsApp.documents.getFirst());
        assertEquals(firstOpen, first.open.get(), "Objects inside lists are restored too");
        assertTrue(IkGuiDemoExamples.documentsApp.closeQueue.isEmpty());
        assertFalse(List.of(names).contains("Changed"));
    }
}
