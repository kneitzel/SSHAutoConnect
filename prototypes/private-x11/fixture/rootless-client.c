/* A real Xlib application with two managed toplevels on one SSH X11 connection. */
#include <X11/Xlib.h>
#include <X11/Xutil.h>
#include <stdio.h>
#include <string.h>

static void draw(Display *display, Window w, GC gc, int dialog) {
    const char *label = dialog ? "Rootless dialog" : "Rootless main";
    XDrawString(display, w, gc, 12, 24, label, (int) strlen(label));
    XWindowAttributes size;
    if (!dialog && XGetWindowAttributes(display, w, &size) &&
        size.width >= 730 && size.height >= 480) {
        XSetForeground(display, gc, 0x446688);
        XFillRectangle(display, w, gc, 700, 450, 30, 30);
        XSetForeground(display, gc, BlackPixel(display, DefaultScreen(display)));
    }
}

int main(void) {
    Display *display = XOpenDisplay(NULL);
    if (!display) return 2;
    Window root = DefaultRootWindow(display);
    Window main = XCreateSimpleWindow(display, root, 40, 35, 310, 190, 0, 0, 0xf0f0f0);
    Window dialog = XCreateSimpleWindow(display, root, 95, 78, 210, 115, 0, 0, 0xcbe4f3);
    GC gc = XCreateGC(display, main, 0, NULL);
    Atom protocols = XInternAtom(display, "WM_PROTOCOLS", False);
    Atom close = XInternAtom(display, "WM_DELETE_WINDOW", False);
    XStoreName(display, main, "Rootless main");
    XStoreName(display, dialog, "Rootless dialog");
    XSetTransientForHint(display, dialog, main);
    XSetWMProtocols(display, main, &close, 1);
    XSetWMProtocols(display, dialog, &close, 1);
    long mask = ExposureMask | StructureNotifyMask | FocusChangeMask | KeyPressMask | ButtonPressMask;
    XSelectInput(display, main, mask);
    XSelectInput(display, dialog, mask);
    XMapWindow(display, main);
    XMapWindow(display, dialog);
    XFlush(display);
    setvbuf(stdout, NULL, _IOLBF, 0);
    puts("ready");
    for (;;) {
        XEvent event;
        XNextEvent(display, &event);
        Window w = event.xany.window;
        if (w != main && w != dialog) continue;
        int is_dialog = w == dialog;
        const char *name = is_dialog ? "dialog" : "main";
        switch (event.type) {
        case Expose:
            draw(display, w, gc, is_dialog);
            break;
        case FocusIn:
            printf("focus %s\n", name);
            break;
        case ButtonPress:
            printf("button %s %d %d\n", name, event.xbutton.x, event.xbutton.y);
            break;
        case KeyPress: {
            char value[8] = {0};
            int n = XLookupString(&event.xkey, value, sizeof value, NULL, NULL);
            if (n > 0) printf("key %s %.*s\n", name, n, value);
            if (!is_dialog && n == 1 && value[0] == 's') XResizeWindow(display, main, 420, 260);
            break;
        }
        case ConfigureNotify:
            printf("size %s %d %d\n", name, event.xconfigure.width, event.xconfigure.height);
            break;
        case ClientMessage:
            if (event.xclient.message_type != protocols || event.xclient.format != 32 ||
                (Atom) event.xclient.data.l[0] != close) break;
            printf("close %s\n", name);
            if (!is_dialog) { XCloseDisplay(display); return 0; }
            XDestroyWindow(display, dialog);
            dialog = None;
            break;
        }
    }
}
