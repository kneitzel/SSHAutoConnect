/* Xlib roundtrip against a display inside the disposable sshd fixture. */
#include <stdio.h>
#include <string.h>
#include <X11/Xlib.h>
#include <X11/Xauth.h>

int main(int argc, char **argv) {
    if (argc != 2 && argc != 3) return 2;
    int hold = argc == 3 && strcmp(argv[2], "hold") == 0;
    if (argc == 3 && !hold) {
        if (strcmp(argv[2], "fixture-auth") != 0) return 2;
        Xauth *entry = XauReadAuth(stdin);
        if (!entry) return 2;
        XSetAuthorization(entry->name, entry->name_length, entry->data, entry->data_length);
        XauDisposeAuth(entry);
    }
    Display *display = XOpenDisplay(argv[1]);
    if (!display) return 1;
    Window focus;
    int revert;
    XGetInputFocus(display, &focus, &revert);
    printf("VENDOR=%s\n", ServerVendor(display));
    if (hold) {
        fflush(stdout);
        if (getchar() == EOF) return 2;
        XGetInputFocus(display, &focus, &revert);
    }
    XCloseDisplay(display);
    return 0;
}
