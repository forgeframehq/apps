/* The phone test: an original little program (no game content) that exercises what the port must get right:
 * drawing, the on-screen controls and sound. Move the marker with the pad; the action keys recolour it and beep. */
#define COBJMACROS
#include <windows.h>
#include <d3d8.h>
#include <dsound.h>
void *memset(void *d, int c, size_t n) { volatile char *p = d; while (n--) *p++ = (char)c; return d; }
typedef struct { float x, y, z, rhw; DWORD c; } V;
static float g_x = 320, g_y = 240;
static DWORD g_col = 0xffffc107;
static const BYTE g_keys[8] = { 'S', 'D', 'A', 'W', VK_SPACE, VK_RETURN, VK_SHIFT, VK_ESCAPE };
static const DWORD g_cols[8] = { 0xffff4040, 0xff40ff40, 0xff4080ff, 0xffff40ff, 0xff40ffff, 0xffffffff, 0xffff8000, 0xff808080 };
static LRESULT CALLBACK wp(HWND h, UINT m, WPARAM w, LPARAM l) { return DefWindowProcA(h, m, w, l); }
static void quad(IDirect3DDevice8 *v, float x, float y, float w, float h, DWORD c, DWORD c2) {
    V t[4] = { { x, y, .5f, 1, c }, { x + w, y, .5f, 1, c }, { x, y + h, .5f, 1, c2 }, { x + w, y + h, .5f, 1, c2 } };
    IDirect3DDevice8_DrawPrimitiveUP(v, D3DPT_TRIANGLESTRIP, 2, t, sizeof(V));
}
static IDirectSoundBuffer *beep_make(HWND w) {
    IDirectSound *ds; IDirectSoundBuffer *b = 0; void *p; DWORD n;
    if (DirectSoundCreate(0, &ds, 0)) return 0;
    IDirectSound_SetCooperativeLevel(ds, w, 2);
    WAVEFORMATEX f; memset(&f, 0, sizeof f);
    f.wFormatTag = 1; f.nChannels = 1; f.nSamplesPerSec = 22050; f.wBitsPerSample = 16; f.nBlockAlign = 2; f.nAvgBytesPerSec = 44100;
    DSBUFFERDESC d; memset(&d, 0, sizeof d);
    d.dwSize = sizeof d; d.dwFlags = DSBCAPS_CTRLVOLUME; d.dwBufferBytes = 8820; d.lpwfxFormat = &f;
    if (IDirectSound_CreateSoundBuffer(ds, &d, &b, 0)) return 0;
    if (IDirectSoundBuffer_Lock(b, 0, 8820, &p, &n, 0, 0, 0)) return 0;
    for (int i = 0; i < 4410; i++) { int s = i % 50; ((short *)p)[i] = (short)((s < 25 ? s : 50 - s) * 640 - 8000); }
    IDirectSoundBuffer_Unlock(b, p, n, 0, 0);
    return b;
}
void start(void) {
    WNDCLASSA wc; memset(&wc, 0, sizeof wc);
    wc.lpfnWndProc = wp; wc.lpszClassName = "t";
    RegisterClassA(&wc);
    HWND w = CreateWindowExA(0, "t", "t", 0, 0, 0, 640, 480, 0, 0, 0, 0);
    IDirect3D8 *d = Direct3DCreate8(220);
    IDirect3DDevice8 *v = 0;
    D3DPRESENT_PARAMETERS p; memset(&p, 0, sizeof p);
    p.BackBufferWidth = 640; p.BackBufferHeight = 480; p.BackBufferFormat = D3DFMT_X8R8G8B8; p.BackBufferCount = 1;
    p.SwapEffect = D3DSWAPEFFECT_DISCARD; p.hDeviceWindow = w; p.EnableAutoDepthStencil = 1; p.AutoDepthStencilFormat = D3DFMT_D24S8;
    if (IDirect3D8_CreateDevice(d, 0, D3DDEVTYPE_HAL, w, D3DCREATE_HARDWARE_VERTEXPROCESSING, &p, &v)) ExitProcess(2);
    IDirectSoundBuffer *b = beep_make(w);
    int was = 0;
    for (;;) {
        MSG m;
        while (PeekMessageA(&m, 0, 0, 0, PM_REMOVE)) DispatchMessageA(&m);
        if (GetAsyncKeyState(VK_LEFT) & 0x8000) g_x -= 4;
        if (GetAsyncKeyState(VK_RIGHT) & 0x8000) g_x += 4;
        if (GetAsyncKeyState(VK_UP) & 0x8000) g_y -= 4;
        if (GetAsyncKeyState(VK_DOWN) & 0x8000) g_y += 4;
        if (g_x < 40) g_x = 40;
        if (g_x > 600) g_x = 600;
        if (g_y < 40) g_y = 40;
        if (g_y > 440) g_y = 440;
        int now = 0;
        for (int i = 0; i < 8; i++) if (GetAsyncKeyState(g_keys[i]) & 0x8000) { now |= 1 << i; if (!(was >> i & 1)) g_col = g_cols[i]; }
        if ((now & ~was) && b) { IDirectSoundBuffer_SetCurrentPosition(b, 0); IDirectSoundBuffer_Play(b, 0, 0, 0); }
        was = now;
        IDirect3DDevice8_Clear(v, 0, 0, D3DCLEAR_TARGET | D3DCLEAR_ZBUFFER, 0xff101820, 1.f, 0);
        IDirect3DDevice8_BeginScene(v);
        IDirect3DDevice8_SetRenderState(v, D3DRS_LIGHTING, 0);
        IDirect3DDevice8_SetRenderState(v, D3DRS_CULLMODE, D3DCULL_NONE);
        IDirect3DDevice8_SetVertexShader(v, D3DFVF_XYZRHW | D3DFVF_DIFFUSE);
        quad(v, 0, 0, 640, 480, 0xff204060, 0xff103018);
        quad(v, g_x - 36, g_y - 36, 72, 72, g_col, 0xff202020);
        IDirect3DDevice8_EndScene(v);
        IDirect3DDevice8_Present(v, 0, 0, 0, 0);
    }
}
