/* A normal Xlib producer and observer for the isolated helper acceptance test. */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <X11/Xlib.h>
#include <X11/Xutil.h>
#include <X11/Xlib-xcb.h>
#include <X11/Xatom.h>

static int last_error;
static int record_error(Display *d, XErrorEvent *e) {
    (void)d;
    last_error = e->error_code;
    return 0;
}

static int produce(Display *d, Window root) {
    Pixmap map = XCreatePixmap(d, root, 1, 1, 24);
    XImage *image = XCreateImage(d, DefaultVisual(d, 0), 24, ZPixmap,
                                 0, calloc(1, 4), 1, 1, 32, 0);
    if (!image) return 2;
    XPutPixel(image, 0, 0, 0x445566);
    XPutImage(d, map, DefaultGC(d, 0), image, 0, 0, 0, 0, 1, 1);
    XDestroyImage(image);
    XSetSelectionOwner(d, XA_PRIMARY, root, CurrentTime);
    XSetInputFocus(d, root, RevertToNone, CurrentTime);
    XChangeProperty(d, root, XA_WM_NAME, XA_STRING, 8, PropModeReplace,
                    (const unsigned char *)"shared", 6);
    XSync(d, False);
    printf("PIXMAP=%lu\n", map);
    fflush(stdout);
    xcb_connection_t *connection = XGetXCBConnection(d);
    xcb_get_input_focus_cookie_t pending = {0};
    while (1) {
        int command = getchar();
        if (command == EOF || command == 'q') return 0;
        if (command == 'a') _exit(0); /* Drop the socket without XCloseDisplay. */
        if (command == 'p') {
            pending = xcb_get_input_focus(connection);
            if (xcb_flush(connection) <= 0) return 2;
            puts("REPLY-DEFERRED");
            fflush(stdout);
        }
        if (command == 'f') {
            xcb_get_input_focus_reply_t *reply = xcb_get_input_focus_reply(connection, pending, NULL);
            if (!reply || reply->focus != root) return 2;
            free(reply);
            puts("ROUNDTRIP");
            fflush(stdout);
        }
    }
}

static int inspect(Display *d, Window root, Pixmap map, int shared, int retired) {
    Window owner = XGetSelectionOwner(d, XA_PRIMARY);
    Window focus, geometry_root;
    int revert, x, y;
    unsigned width, height, border, depth;
    XGetInputFocus(d, &focus, &revert);
    if (owner != (shared ? root : None) || focus != ((shared || retired) ? root : PointerRoot))
        return 2;

    unsigned char *data = NULL;
    Atom actual_type;
    int format;
    unsigned long count, remaining;
    if (XGetWindowProperty(d, root, XA_WM_NAME, 0, 10, False, XA_STRING, &actual_type,
                           &format, &count, &remaining, &data) != Success) return 2;
    int property_ok = (shared || retired)
        ? actual_type == XA_STRING && count == 6 && memcmp(data, "shared", 6) == 0
        : actual_type == None;
    XFree(data);
    if (!property_ok) return 2;

    XSetErrorHandler(record_error);
    Status exists = XGetGeometry(d, map, &geometry_root, &x, &y, &width, &height, &border, &depth);
    if (!shared) return !exists && last_error == BadDrawable ? 0 : 2;
    if (!exists || geometry_root != root || width != 1 || height != 1 || depth != 24) return 2;
    XImage *image = XGetImage(d, map, 0, 0, 1, 1, AllPlanes, ZPixmap);
    if (!image) return 2;
    int correct = XGetPixel(image, 0, 0) == 0x445566;
    XDestroyImage(image);
    return correct ? 0 : 2;
}

int main(int argc, char **argv) {
    if (argc != 3 && argc != 4) return 2;
    Display *display = XOpenDisplay(argv[1]);
    if (!display) return 1;
    Window root = DefaultRootWindow(display);
    int status;
    if (argc == 3 && strcmp(argv[2], "produce") == 0) {
        status = produce(display, root);
    } else if (argc == 4 && strcmp(argv[2], "observe") == 0) {
        char mode[32];
        puts("READY");
        fflush(stdout);
        while (fgets(mode, sizeof(mode), stdin)) {
            mode[strcspn(mode, "\n")] = 0;
            last_error = 0;
            status = inspect(display, root, strtoul(argv[3], NULL, 10),
                             strcmp(mode, "shared") == 0, strcmp(mode, "retired") == 0);
            printf("CHECK-%d\n", status);
            fflush(stdout);
        }
        status = 0;
    } else if (argc == 4) {
        status = inspect(display, root, strtoul(argv[3], NULL, 10),
                         strcmp(argv[2], "shared") == 0, strcmp(argv[2], "retired") == 0);
    } else {
        status = 2;
    }
    XCloseDisplay(display);
    return status;
}
