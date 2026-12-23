package com.majkeylab.seliadocs.pdf;

import android.os.Bundle;
import android.os.ParcelFileDescriptor;

interface IPdfRenderService {
    Bundle inspect(in ParcelFileDescriptor pdf);
    // Writes width * height RGBA_8888 pixels: the part of the scaled page that starts at (left, top).
    Bundle renderPage(
        in ParcelFileDescriptor pdf,
        int pageIndex,
        int pageWidth,
        int pageHeight,
        int left,
        int top,
        int width,
        int height,
        in ParcelFileDescriptor output
    );
    Bundle selectText(
        in ParcelFileDescriptor pdf,
        int pageIndex,
        float startX,
        float startY,
        float endX,
        float endY
    );
    Bundle searchText(in ParcelFileDescriptor pdf, int pageIndex, String query);
}
