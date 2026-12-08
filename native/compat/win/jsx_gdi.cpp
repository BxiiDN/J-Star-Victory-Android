/*
 * jsx_gdi.cpp -- GDI subset for the jsp-vs-ex overlays on Android (see jsx_gdi.h).
 * Memory DCs and 32-bit DIB sections are plain allocations; DrawTextW is laid out by
 * the host (Android Paint) through JsxHostApi::text_draw. Without that callback the
 * text is simply not drawn (the overlay keeps its background).
 */
#include "jsx_win32_extra.h"
#include "jsx_host_api.h"

#include <stddef.h>
#include <stdlib.h>
#include <string.h>
#include <vector>

enum jsx_gdi_kind { JSX_GDI_DC = 1, JSX_GDI_BITMAP, JSX_GDI_FONT };

struct jsx_gdi_obj {
    int kind;
    /* DC */
    jsx_gdi_obj* bitmap;
    jsx_gdi_obj* font;
    COLORREF color;
    int bk_mode;
    /* bitmap */
    uint32_t* bits;
    int w, h;
    bool bottom_up;
    /* font */
    int cell_px, weight;
};

static jsx_gdi_obj* jsx_gdi_new(int kind)
{
    jsx_gdi_obj* o = (jsx_gdi_obj*)calloc(1, sizeof(jsx_gdi_obj));
    if (o) o->kind = kind;
    return o;
}

extern "C" HDC CreateCompatibleDC(HDC)
{
    jsx_gdi_obj* dc = jsx_gdi_new(JSX_GDI_DC);
    if (dc) { dc->color = 0; dc->bk_mode = OPAQUE; }
    return dc;
}

extern "C" BOOL DeleteDC(HDC dc)
{
    if (!dc || dc->kind != JSX_GDI_DC) return FALSE;
    free(dc);
    return TRUE;
}

extern "C" HBITMAP CreateDIBSection(HDC, const BITMAPINFO* bi, UINT, void** bits, HANDLE, DWORD)
{
    if (bits) *bits = nullptr;
    if (!bi || bi->bmiHeader.biBitCount != 32 || bi->bmiHeader.biCompression != BI_RGB) return nullptr;
    const int w = bi->bmiHeader.biWidth, h = bi->bmiHeader.biHeight < 0 ? -bi->bmiHeader.biHeight : bi->bmiHeader.biHeight;
    if (w <= 0 || h <= 0 || w > 8192 || h > 8192) return nullptr;
    jsx_gdi_obj* bm = jsx_gdi_new(JSX_GDI_BITMAP);
    if (!bm) return nullptr;
    bm->bits = (uint32_t*)calloc((size_t)w * h, 4);
    if (!bm->bits) { free(bm); return nullptr; }
    bm->w = w; bm->h = h; bm->bottom_up = bi->bmiHeader.biHeight > 0;
    if (bits) *bits = bm->bits;
    return bm;
}

extern "C" HFONT CreateFontW(int height, int, int, int, int weight, DWORD, DWORD, DWORD, DWORD, DWORD, DWORD, DWORD, DWORD, LPCWSTR)
{
    jsx_gdi_obj* f = jsx_gdi_new(JSX_GDI_FONT);
    if (!f) return nullptr;
    /* Positive: cell height. Negative: character height, about 85% of the cell for a UI face. */
    f->cell_px = height >= 0 ? height : (-height * 100 + 42) / 85;
    if (f->cell_px <= 0) f->cell_px = 16;
    f->weight = weight > 0 ? weight : FW_NORMAL;
    return f;
}

extern "C" HGDIOBJ SelectObject(HDC dc, HGDIOBJ obj)
{
    if (!dc || dc->kind != JSX_GDI_DC || !obj) return nullptr;
    jsx_gdi_obj* old = nullptr;
    if (obj->kind == JSX_GDI_BITMAP) { old = dc->bitmap; dc->bitmap = obj; }
    else if (obj->kind == JSX_GDI_FONT) { old = dc->font; dc->font = obj; }
    /* Win32 hands back the stock object the DC started with; a null stand-in is enough
     * for the glue, which only ever selects it back. */
    static jsx_gdi_obj stock_bitmap = { JSX_GDI_BITMAP }, stock_font = { JSX_GDI_FONT };
    if (!old) old = obj->kind == JSX_GDI_BITMAP ? &stock_bitmap : &stock_font;
    return old;
}

extern "C" BOOL DeleteObject(HGDIOBJ obj)
{
    if (!obj) return FALSE;
    if (obj->kind == JSX_GDI_BITMAP && obj->bits == nullptr && obj->w == 0) return TRUE;   /* stock */
    if (obj->kind == JSX_GDI_FONT && obj->cell_px == 0) return TRUE;                       /* stock */
    if (obj->kind == JSX_GDI_BITMAP) free(obj->bits);
    if (obj->kind == JSX_GDI_BITMAP || obj->kind == JSX_GDI_FONT) { free(obj); return TRUE; }
    return FALSE;
}

extern "C" int SetBkMode(HDC dc, int mode)
{
    if (!dc || dc->kind != JSX_GDI_DC) return 0;
    const int old = dc->bk_mode; dc->bk_mode = mode; return old;
}

extern "C" COLORREF SetTextColor(HDC dc, COLORREF color)
{
    if (!dc || dc->kind != JSX_GDI_DC) return 0;
    const COLORREF old = dc->color; dc->color = color; return old;
}

extern "C" int DrawTextW(HDC dc, LPCWSTR text, int count, RECT* rc, UINT fmt)
{
    if (!dc || dc->kind != JSX_GDI_DC || !text || !rc) return 0;
    jsx_gdi_obj* bm = dc->bitmap;
    if (!bm || !bm->bits) return 0;
    const int cell = dc->font && dc->font->cell_px > 0 ? dc->font->cell_px : 16;
    if (!g_jsx_host || g_jsx_host->size < offsetof(JsxHostApi, text_draw) + sizeof(void*) || !g_jsx_host->text_draw)
        return cell;
    /* wchar_t is 32-bit here: UTF-32 to UTF-16 for the host. */
    std::vector<uint16_t> u16;
    for (int i = 0; count < 0 ? text[i] != 0 : i < count; i++) {
        uint32_t c = (uint32_t)text[i];
        if (c >= 0x10000u && c <= 0x10FFFFu) {
            c -= 0x10000u;
            u16.push_back((uint16_t)(0xD800u + (c >> 10)));
            u16.push_back((uint16_t)(0xDC00u + (c & 0x3FFu)));
        } else {
            u16.push_back((uint16_t)c);
        }
    }
    const int align = (fmt & DT_CENTER) ? 1 : (fmt & DT_RIGHT) ? 2 : 0;
    const int valign = (fmt & DT_VCENTER) ? 1 : (fmt & DT_BOTTOM) ? 2 : 0;
    /* The glue's DIBs are all top-down (negative biHeight); a bottom-up one would need the
     * host to draw mirrored, which nothing asks for. */
    if (bm->bottom_up) return cell;
    const int t = rc->top, b = rc->bottom;
    g_jsx_host->text_draw(bm->bits, bm->w, bm->h, u16.data(), (int)u16.size(), cell,
                          dc->font ? dc->font->weight : FW_NORMAL, dc->color,
                          rc->left, t, rc->right, b, align, valign);
    return cell;
}

extern "C" BOOL GdiFlush(void) { return TRUE; }
