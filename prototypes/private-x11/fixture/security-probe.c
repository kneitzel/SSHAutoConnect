#include <X11/Xlib.h>
#include <X11/Xutil.h>
#include <X11/keysym.h>
#include <X11/extensions/security.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <poll.h>
#include <sys/socket.h>
#include <unistd.h>

/* All IDs used here refer to fixture-owned windows on the disposable display. */
static int error_code;
static int record_error(Display *display, XErrorEvent *event) {
    (void) display;
    error_code = event->error_code;
    return 0;
}

/* Return the error for one operation, separating it from the next X request. */
static int finish(Display *display) {
    XSync(display, False);
    int status = error_code;
    error_code = 0;
    return status;
}

/* Hold a colored window, property and focus on the trusted side. */
static Window make_owner(Display *display) {
    Window root = DefaultRootWindow(display);
    Window window = XCreateSimpleWindow(display, root, 40, 40, 100, 80, 0, 0, 0xff0000);
    Atom property = XInternAtom(display, "_SSHAUTOCONNECT_TEST_PRIVATE", False);
    Atom type = XInternAtom(display, "STRING", False);
    const unsigned char value[] = "fixture-secret";
    XChangeProperty(display, window, property, type, 8, PropModeReplace, value, sizeof value - 1);
    XMapRaised(display, window);
    XSetInputFocus(display, window, RevertToParent, CurrentTime);
    return finish(display) == 0 ? window : None;
}

/* Keeps the reference server's trusted fixture alive across two OpenSSH sessions. */
static int owner(Display *display) {
    Window window = make_owner(display);
    if (window == None) return 1;
    printf("%lu\n", window);
    fflush(stdout);
    (void) getchar();
    return 0;
}

/* Check positive own-window behavior and compare the same foreign operations in both modes. */
static int check_access(Display *display, Window foreign, int trusted, int private) {
    int opcode, first_event, first_error;
    int security = XQueryExtension(display, "SECURITY", &opcode, &first_event, &first_error);
    int count, listed = 0;
    char **extensions = XListExtensions(display, &count);
    for (int i = 0; i < count; ++i) if (!strcmp(extensions[i], "SECURITY")) listed = 1;
    if (extensions) XFreeExtensionList(extensions);

    char keys[32];
    XQueryKeymap(display, keys);
    KeyCode shift = XKeysymToKeycode(display, XK_Shift_L);
    int key_visible = !!(keys[shift / 8] & (1 << (shift % 8)));
    XSetInputFocus(display, foreign, RevertToParent, CurrentTime);
    int focus_error = finish(display);

    Atom property = XInternAtom(display, "_SSHAUTOCONNECT_TEST_PRIVATE", False);
    Atom actual_type;
    int format;
    unsigned long items, remaining;
    unsigned char *data = NULL;
    XGetWindowProperty(display, foreign, property, 0, 16, False, AnyPropertyType,
                       &actual_type, &format, &items, &remaining, &data);
    int property_error = finish(display);
    int property_visible = data && items == 14 && !memcmp(data, "fixture-secret", 14);
    if (data) XFree(data);

    XImage *image = XGetImage(display, foreign, 2, 2, 1, 1, AllPlanes, ZPixmap);
    int image_error = finish(display);
    int image_visible = image && XGetPixel(image, 0, 0) == 0xff0000;
    if (image) XDestroyImage(image);

    Window own = XCreateSimpleWindow(display, DefaultRootWindow(display), 200, 200, 5, 5, 0, 0, 0x123456);
    XMapWindow(display, own);
    XChangeProperty(display, own, property, XInternAtom(display, "STRING", False),
                    8, PropModeReplace, (const unsigned char *) "ok", 2);
    image = XGetImage(display, own, 0, 0, 1, 1, AllPlanes, ZPixmap);
    int own_image = image && XGetPixel(image, 0, 0) == 0x123456;
    if (image) XDestroyImage(image);
    int own_error = finish(display);

    printf("%s%s SECURITY=%d listed=%d key=%d focus-error=%d property-error=%d property=%d "
           "image-error=%d image=%d own=%d own-error=%d\n",
           private ? "private " : "", trusted ? "trusted" : "untrusted",
           security, listed, key_visible, focus_error,
           property_error, property_visible, image_error, image_visible, own_image, own_error);
    if (!own_image || own_error || security != trusted || listed != trusted ||
        key_visible != trusted ||
        image_visible != trusted) return 1;
    if (trusted) return focus_error || property_error || image_error || !property_visible;
    if (private) return focus_error != BadWindow || property_error != BadWindow || image_error != BadDrawable;
    /* SECURITY leaves the property policy to the server. Report the observed behavior above. */
    return !focus_error;
}

/* Checks genuine mixed-trust Xlib clients on one authenticated WeirdX SSH forwarding. */
static int private_check(Display *display) {
    int major, minor;
    if (!XSecurityQueryExtension(display, &major, &minor) || major != 1 || minor != 0) return 1;
    Window window = make_owner(display);
    if (window == None) return 1;
    puts("ready");
    fflush(stdout);
    if (getchar() == EOF || check_access(display, window, 1, 1)) return 1;
    Xauth input = {.name_length = 18, .name = "MIT-MAGIC-COOKIE-1"};
    XSecurityAuthorizationAttributes attributes = {.timeout = 20, .trust_level = XSecurityClientUntrusted};
    XSecurityAuthorization id;
    Xauth *authorization = XSecurityGenerateAuthorization(display, &input,
            XSecurityTimeout | XSecurityTrustLevel, &attributes, &id);
    if (!authorization) return 1;
    XSetAuthorization(authorization->name, authorization->name_length,
                      authorization->data, authorization->data_length);
    Display *guest = XOpenDisplay(NULL);
    if (!guest || check_access(guest, window, 0, 1)) return 1;
    if (!XSecurityRevokeAuthorization(display, id) || finish(display)) return 1;
    struct pollfd connection = {.fd = ConnectionNumber(guest), .events = POLLIN};
    char pending;
    if (poll(&connection, 1, 3000) != 1 ||
        recv(connection.fd, &pending, 1, MSG_PEEK) != 0) return 1;
    if (XOpenDisplay(NULL)) return 1;
    XSecurityFreeXauth(authorization);
    printf("private SECURITY %d.%d revoked the live client and denied reconnect\n", major, minor);
    return 0;
}

/* Checks that the adapter's ordinary proxy cookie enters a restricted display. */
static int restricted_check(Display *display) {
    int opcode, event, error, count;
    if (XQueryExtension(display, "SECURITY", &opcode, &event, &error)) return 1;
    char **extensions = XListExtensions(display, &count);
    for (int i = 0; i < count; ++i) if (!strcmp(extensions[i], "SECURITY")) return 1;
    if (extensions) XFreeExtensionList(extensions);
    Window root = DefaultRootWindow(display);
    XImage *root_image = XGetImage(display, root, 0, 0, 1, 1, AllPlanes, ZPixmap);
    if (root_image || finish(display) != BadDrawable) return 1;
    Window own = make_owner(display);
    if (own == None) return 1;
    XImage *image = XGetImage(display, own, 2, 2, 1, 1, AllPlanes, ZPixmap);
    if (!image || XGetPixel(image, 0, 0) != 0xff0000 || finish(display)) return 1;
    XDestroyImage(image);
    puts("private proxy cookie admitted as untrusted; root image and SECURITY denied");
    return 0;
}

/* Exercise X.Org's authorization lifetime using a local trusted management connection. */
static int lifecycle(Display *display) {
    int major, minor;
    if (!XSecurityQueryExtension(display, &major, &minor) || major != 1 || minor != 0) return 1;
    Xauth input = {.name_length = 18, .name = "MIT-MAGIC-COOKIE-1"};
    XSecurityAuthorizationAttributes attributes = {.timeout = 1, .trust_level = XSecurityClientUntrusted};
    XSecurityAuthorization id;
    Xauth *authorization = XSecurityGenerateAuthorization(display, &input,
            XSecurityTimeout | XSecurityTrustLevel, &attributes, &id);
    if (!authorization) return 1;
    XSetAuthorization(authorization->name, authorization->name_length,
                      authorization->data, authorization->data_length);
    Display *initial = XOpenDisplay(NULL);
    if (!initial) return 1;
    sleep(2);
    /* A live client postpones expiry. */
    XNoOp(initial);
    XSync(initial, False);
    XCloseDisplay(initial);
    sleep(3);
    Display *expired = XOpenDisplay(NULL);
    XSecurityFreeXauth(authorization);
    if (expired) { XCloseDisplay(expired); return 1; }

    attributes.timeout = 60;
    authorization = XSecurityGenerateAuthorization(display, &input,
            XSecurityTimeout | XSecurityTrustLevel, &attributes, &id);
    if (!authorization) return 1;
    XSetAuthorization(authorization->name, authorization->name_length,
                      authorization->data, authorization->data_length);
    Display *reusable = XOpenDisplay(NULL);
    if (!reusable) return 1;
    XCloseDisplay(reusable);
    if (!XSecurityRevokeAuthorization(display, id) || finish(display)) return 1;
    Display *revoked = XOpenDisplay(NULL);
    XSecurityFreeXauth(authorization);
    if (revoked) { XCloseDisplay(revoked); return 1; }
    printf("SECURITY %d.%d generation, idle expiry and revocation passed\n", major, minor);
    return 0;
}

int main(int argc, char **argv) {
    if (argc != 2 && argc != 3) return 2;
    Display *display = XOpenDisplay(NULL);
    if (!display) return 2;
    XSetErrorHandler(record_error);
    int result = 2;
    if (argc == 2 && !strcmp(argv[1], "owner")) result = owner(display);
    if (argc == 2 && !strcmp(argv[1], "lifecycle")) result = lifecycle(display);
    if (argc == 2 && !strcmp(argv[1], "private")) result = private_check(display);
    if (argc == 2 && !strcmp(argv[1], "restricted")) result = restricted_check(display);
    if (argc == 3 && (!strcmp(argv[1], "trusted") || !strcmp(argv[1], "untrusted"))) {
        char *end;
        Window foreign = strtoul(argv[2], &end, 10);
        if (!*end && foreign != None) result = check_access(display, foreign, !strcmp(argv[1], "trusted"), 0);
    }
    XCloseDisplay(display);
    return result;
}
