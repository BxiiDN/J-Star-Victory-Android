/*
 * jsx_gdi.h -- the small part of GDI the jsp-vs-ex glue uses to draw the text of its
 * own overlays (FPS counter, "KOs to win", "Player N's turn"): a memory DC, a 32-bit
 * DIB section, a font, a text colour and DrawTextW. Android build only.
 *
 * The bitmap is plain memory; DrawTextW hands the string to the host, which lays it
 * out with Android's text engine (Canvas/Paint) into the same pixels. Implemented in
 * jsx_gdi.cpp.
 */
#ifndef JSX_GDI_H
#define JSX_GDI_H

#include <stdint.h>
#include <wchar.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct jsx_gdi_obj* HGDIOBJ;
typedef HGDIOBJ HDC;
typedef HGDIOBJ HBITMAP;
typedef HGDIOBJ HFONT;
typedef uint32_t COLORREF;

#ifndef JSX_HAVE_RECT
#define JSX_HAVE_RECT
typedef struct { int32_t left, top, right, bottom; } RECT;
#endif

typedef struct {
    uint32_t biSize;
    int32_t  biWidth, biHeight;
    uint16_t biPlanes, biBitCount;
    uint32_t biCompression, biSizeImage;
    int32_t  biXPelsPerMeter, biYPelsPerMeter;
    uint32_t biClrUsed, biClrImportant;
} BITMAPINFOHEADER;
typedef struct { uint8_t rgbBlue, rgbGreen, rgbRed, rgbReserved; } RGBQUAD;
typedef struct { BITMAPINFOHEADER bmiHeader; RGBQUAD bmiColors[1]; } BITMAPINFO;

#define RGB(r, g, b) ((COLORREF)(((uint32_t)(uint8_t)(r)) | ((uint32_t)(uint8_t)(g) << 8) | ((uint32_t)(uint8_t)(b) << 16)))
#define BI_RGB            0
#define DIB_RGB_COLORS    0
#define TRANSPARENT       1
#define OPAQUE            2
#define FW_NORMAL         400
#define FW_MEDIUM         500
#define FW_SEMIBOLD       600
#define FW_BOLD           700
#define DEFAULT_CHARSET   1
#define CLEARTYPE_QUALITY 5
#define ANTIALIASED_QUALITY 4
#define DT_TOP            0x0000
#define DT_LEFT           0x0000
#define DT_CENTER         0x0001
#define DT_RIGHT          0x0002
#define DT_VCENTER        0x0004
#define DT_BOTTOM         0x0008
#define DT_WORDBREAK      0x0010
#define DT_SINGLELINE     0x0020
#define DT_NOCLIP         0x0100

HDC      CreateCompatibleDC(HDC dc);
BOOL     DeleteDC(HDC dc);
HBITMAP  CreateDIBSection(HDC dc, const BITMAPINFO* bi, UINT usage, void** bits, HANDLE section, DWORD offset);
HFONT    CreateFontW(int height, int width, int escapement, int orientation, int weight,
                     DWORD italic, DWORD underline, DWORD strike, DWORD charset, DWORD out_precision,
                     DWORD clip_precision, DWORD quality, DWORD pitch_family, LPCWSTR face);
HGDIOBJ  SelectObject(HDC dc, HGDIOBJ obj);
BOOL     DeleteObject(HGDIOBJ obj);
int      SetBkMode(HDC dc, int mode);
COLORREF SetTextColor(HDC dc, COLORREF color);
int      DrawTextW(HDC dc, LPCWSTR text, int count, RECT* rect, UINT format);
BOOL     GdiFlush(void);

#ifdef __cplusplus
}
#endif
#endif /* JSX_GDI_H */
