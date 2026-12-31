// Copyright (c) 2015 The Chromium Embedded Framework Authors. All rights
// reserved. Use of this source code is governed by a BSD-style license that
// can be found in the LICENSE file.

#include "util.h"

#include <X11/Xlib.h>
#include <X11/Xutil.h>
#undef Success

#include <cstring>

#include "include/base/cef_callback.h"

#include "jni_util.h"
#include "temp_window.h"

namespace util {

namespace {

void X_XMoveResizeWindow(unsigned long browserHandle,
                         int x,
                         int y,
                         unsigned int width,
                         unsigned int height) {
  ::Display* xdisplay = (::Display*)TempWindow::GetDisplay();
  XMoveResizeWindow(xdisplay, browserHandle, 0, 0, width, height);
  XFlush(xdisplay);
}

void X_XReparentWindow(unsigned long browserHandle,
                       unsigned long parentDrawable) {
  ::Display* xdisplay = (::Display*)TempWindow::GetDisplay();
  XReparentWindow(xdisplay, browserHandle, parentDrawable, 0, 0);
  XFlush(xdisplay);
}

void X_XSync(bool discard) {
  ::Display* xdisplay = (::Display*)TempWindow::GetDisplay();
  XSync(xdisplay, discard);
}

// AWT gives the X focus to a hidden child of its top-level window.
bool IsAwtFocusWindow(::Display* xdisplay, ::Window window) {
  XClassHint hint = {};
  if (!XGetClassHint(xdisplay, window, &hint))
    return false;
  const bool result =
      hint.res_name && !strcmp(hint.res_name, "Focus-Proxy-Window");
  XFree(hint.res_name);
  XFree(hint.res_class);
  return result;
}

}  // namespace

bool g_setting_focus = false;

// This function is called by LifeSpanHandler::OnAfterCreated().
void AddCefBrowser(CefRefPtr<CefBrowser> browser) {
  // TODO(jcef): Implement this function stub to do some platform dependent
  // tasks for the browser reference like registering mouse events.

  UNUSED(browser);
}

// This function is called by LifeSpanHandler::DoClose().
void DestroyCefBrowser(CefRefPtr<CefBrowser> browser) {
  browser->GetHost()->CloseBrowser(true);
}

CefWindowHandle GetWindowHandle(JNIEnv* env, jobject canvas) {
  return GetDrawableOfCanvas(canvas, env);
}

void SetParent(CefWindowHandle browserHandle,
               CefWindowHandle parentHandle,
               base::OnceClosure callback) {
  SetParentSync(browserHandle, parentHandle, nullptr, std::move(callback));
}

void SetParentSync(CefWindowHandle browserHandle,
                   CefWindowHandle parentHandle,
                   CriticalWait* waitCond,
                   base::OnceClosure callback) {
  if (waitCond) {
    waitCond->lock()->Lock();
  }
  if (parentHandle == kNullWindowHandle)
    parentHandle = TempWindow::GetWindowHandle();
  if (parentHandle != kNullWindowHandle && browserHandle != kNullWindowHandle)
    X_XReparentWindow(browserHandle, parentHandle);

  if (waitCond) {
    X_XSync(false);
    waitCond->WakeUp();
    waitCond->lock()->Unlock();
  }
  std::move(callback).Run();
}

CefWindowHandle GetFocusReturnWindow(CefWindowHandle browserHandle,
                                     bool activateAwt) {
  if (browserHandle == kNullWindowHandle)
    return None;
  ::Display* xdisplay = (::Display*)TempWindow::GetDisplay();
  ::Window focused = None;
  int revert_to = RevertToParent;
  XGetInputFocus(xdisplay, &focused, &revert_to);

  // Find whether |focused| is inside the browser, the browser's parent and, if
  // wanted, the AWT focus window next to one of the browser's ancestors.
  ::Window target = None;
  bool done = false;
  for (::Window current = focused; current != None && current != PointerRoot;) {
    ::Window root = None, current_parent = None;
    ::Window* children = nullptr;
    unsigned int count = 0;
    if (!XQueryTree(xdisplay, current, &root, &current_parent, &children,
                    &count)) {
      break;
    }
    for (unsigned int i = 0; activateAwt && !done && i < count; ++i) {
      if (target == None && children[i] == browserHandle) {
        // An earlier blur gave the focus to the browser's parent.
        target = current;
      } else if (target != None && IsAwtFocusWindow(xdisplay, children[i])) {
        target = children[i];
        done = true;
      }
    }
    if (children)
      XFree(children);
    if (current == browserHandle) {
      target = current_parent;
      done = !activateAwt;
    }
    if (done || current == root)
      break;
    current = current_parent;
  }
  return target;
}

void ClearBrowserFocus(CefWindowHandle browserHandle, bool activateAwt) {
  // CEF ignores SetFocus(false) for windowed browsers. If this browser owns X
  // focus, give it back to AWT so AWT receives keyboard input.
  const ::Window target = GetFocusReturnWindow(browserHandle, activateAwt);
  if (target == None)
    return;
  ::Display* xdisplay = (::Display*)TempWindow::GetDisplay();
  XSetInputFocus(xdisplay, target, RevertToParent, CurrentTime);

  XFlush(xdisplay);
}

void SetWindowBounds(CefWindowHandle browserHandle,
                     const CefRect& contentRect) {
  X_XMoveResizeWindow(browserHandle, contentRect.x, contentRect.y,
                      contentRect.width, contentRect.height);
}

void SetWindowSize(CefWindowHandle browserHandle, int width, int height) {
  X_XMoveResizeWindow(browserHandle, 0, 0, width, height);
}

}  // namespace util
