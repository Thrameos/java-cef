// Copyright (c) 2019 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

package org.cef.browser;

import org.cef.callback.CefDragData;
import org.cef.misc.EventFlags;

import java.awt.Point;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.dnd.DnDConstants;
import java.awt.dnd.DropTarget;
import java.awt.dnd.DropTargetDragEvent;
import java.awt.dnd.DropTargetDropEvent;
import java.awt.dnd.DropTargetEvent;
import java.awt.dnd.DropTargetListener;
import java.io.File;
import java.util.List;

class CefDropTargetListener implements DropTargetListener {
    private CefBrowser_N browser_;
    private CefDragData dragData_ = null;
    private int dragOperations_ = CefDragData.DragOperations.DRAG_OPERATION_COPY;
    private int dragModifiers_ = EventFlags.EVENTFLAG_NONE;
    private Point lastLocation_ = null;
    // The page's answer for the current location and action, as a DnDConstants action.
    private int pageAction_ = DnDConstants.ACTION_NONE;
    // CEF answers every dragEnter and dragOver, later and in order. Of the answers that are
    // still to come, the first |staleAnswers_| are for an older location or action.
    private int pendingAnswers_ = 0;
    private int staleAnswers_ = 0;

    CefDropTargetListener(CefBrowser_N browser) {
        browser_ = browser;
    }

    @Override
    public void dragEnter(DropTargetDragEvent event) {
        CreateDragData(event);
        synchronized (this) {
            pendingAnswers_ = 0;
            lastLocation_ = null;
        }
        expectAnswer(event.getLocation());
        browser_.dragTargetDragEnter(
                dragData_, event.getLocation(), dragModifiers_, dragOperations_);
    }

    @Override
    public void dragExit(DropTargetEvent event) {
        AssertDragData();
        browser_.dragTargetDragLeave();
        ClearDragData();
    }

    @Override
    public void dragOver(DropTargetDragEvent event) {
        AssertDragData();
        expectAnswer(event.getLocation());
        browser_.dragTargetDragOver(event.getLocation(), dragModifiers_, dragOperations_);
    }

    @Override
    public void dropActionChanged(DropTargetDragEvent event) {
        updateDragOperations(event);
        // AWT does not call dragOver() for this event. Ask the page about the new action.
        lastLocation_ = null;
        dragOver(event);
    }

    private synchronized void expectAnswer(Point location) {
        // AWT repeats the last dragOver just before a drop. The answer stays valid then.
        if (!location.equals(lastLocation_)) {
            lastLocation_ = location;
            pageAction_ = DnDConstants.ACTION_NONE;
            staleAnswers_ = pendingAnswers_;
        }
        ++pendingAnswers_;
    }

    // Called on the CEF UI thread with the page's answer to a dragEnter or dragOver.
    synchronized void updatePageOperation(int operation) {
        if (pendingAnswers_ > 0) --pendingAnswers_;
        if (staleAnswers_ > 0) {
            --staleAnswers_;
        } else {
            pageAction_ = CefBrowserOsr.getDndAction(operation);
        }
    }

    private void updateDragOperations(DropTargetDragEvent event) {
        switch (event.getDropAction()) {
            case DnDConstants.ACTION_LINK:
                dragOperations_ = CefDragData.DragOperations.DRAG_OPERATION_LINK;
                dragModifiers_ =
                        EventFlags.EVENTFLAG_CONTROL_DOWN | EventFlags.EVENTFLAG_SHIFT_DOWN;
                break;
            case DnDConstants.ACTION_COPY:
                dragOperations_ = CefDragData.DragOperations.DRAG_OPERATION_COPY;
                dragModifiers_ = EventFlags.EVENTFLAG_CONTROL_DOWN;
                break;
            case DnDConstants.ACTION_MOVE:
                dragOperations_ = CefDragData.DragOperations.DRAG_OPERATION_MOVE;
                dragModifiers_ = EventFlags.EVENTFLAG_SHIFT_DOWN;
                break;
            case DnDConstants.ACTION_NONE:
                // The user did not select an action, so use COPY as the default.
                dragOperations_ = CefDragData.DragOperations.DRAG_OPERATION_COPY;
                dragModifiers_ = EventFlags.EVENTFLAG_NONE;
                break;
        }
    }

    @Override
    public void drop(DropTargetDropEvent event) {
        AssertDragData();
        int action;
        synchronized (this) {
            // This is ACTION_NONE if the page refuses or has not answered yet. Waiting for the
            // answer could block the EDT. If the drop is rejected the source keeps its data.
            action = pageAction_;
        }
        browser_.dragTargetDrop(event.getLocation(), dragModifiers_);
        if (action == DnDConstants.ACTION_NONE) {
            event.rejectDrop();
        } else {
            event.acceptDrop(action);
            event.dropComplete(true);
        }
        ClearDragData();
    }

    private void CreateDragData(DropTargetDragEvent event) {
        assert dragData_ == null;
        dragData_ = createDragData(event);
        updateDragOperations(event);
    }

    private void AssertDragData() {
        assert dragData_ != null;
    }

    private void ClearDragData() {
        dragData_ = null;
    }

    private static CefDragData createDragData(DropTargetDragEvent event) {
        CefDragData dragData = CefDragData.create();

        Transferable transferable = event.getTransferable();
        DataFlavor[] flavors = transferable.getTransferDataFlavors();
        for (DataFlavor flavor : flavors) {
            try {
                if (flavor.isFlavorTextType()) {
                    Object ob = transferable.getTransferData(flavor);
                    if (!(ob instanceof String)) continue;
                    dragData.setFragmentText((String) ob);
                } else if (flavor.isFlavorJavaFileListType()) {
                    List<File> files = (List<File>) transferable.getTransferData(flavor);
                    for (File file : files) {
                        dragData.addFile(file.getPath(), file.getName());
                    }
                }
            } catch (Exception e) {
                // Data is no longer available or of unsupported flavor.
                e.printStackTrace();
            }
        }

        return dragData;
    }
}
