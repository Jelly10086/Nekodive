// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0
package io.bk.nekodive.engine.shizuku;

interface IShizukuAgentService {
    boolean ping();
    byte[] captureScreenJpeg(int maxLongEdge, int quality);
    boolean tap(int x, int y);
    boolean swipe(int x1, int y1, int x2, int y2, long durationMs);
    boolean pressKey(int keyCode);
    boolean inputText(String text);
    boolean launchPackage(String pkg);
    String getTopComponent();
    boolean enableAccessibility(String componentName);
    void destroy();
}
