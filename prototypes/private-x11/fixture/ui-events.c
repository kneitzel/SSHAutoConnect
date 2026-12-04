/* Native Xlib observer for the disposable UI fixture. */
#include <X11/Xlib.h>
#include <X11/Xutil.h>
#include <X11/keysym.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

int main(int argc, char **argv) {
    Display *d = XOpenDisplay(NULL);
    if (!d) return 2;
    Atom protocols = XInternAtom(d, "WM_PROTOCOLS", False);
    Atom close = XInternAtom(d, "WM_DELETE_WINDOW", False);
    if (argc == 2 && strcmp(argv[1],"focus-peer")==0) {
        Window peer = XCreateSimpleWindow(d,DefaultRootWindow(d),0,0,50,50,0,0,0);
        XMapWindow(d,peer);
        XSetInputFocus(d,peer,RevertToPointerRoot,CurrentTime);
        XSync(d,False);
        usleep(300000);
        XCloseDisplay(d); return 0;
    }
    int managed = argc == 2 && strcmp(argv[1], "managed") == 0;
    if (argc == 2 && !managed) {
        /* Act as the native test desktop's window manager. */
        XEvent event = {0};
        event.xclient.type = ClientMessage;
        event.xclient.window = strtoul(argv[1], NULL, 0);
        event.xclient.message_type = protocols;
        event.xclient.format = 32;
        event.xclient.data.l[0] = close;
        XSendEvent(d, event.xclient.window, False, NoEventMask, &event);
        XCloseDisplay(d);
        return 0;
    }
    Window root = DefaultRootWindow(d);
    Window w = XCreateSimpleWindow(d,root,20,20,180,120,0,0,WhitePixel(d,0));
    XSelectInput(d,w,StructureNotifyMask|ButtonPressMask|ButtonReleaseMask|KeyPressMask|KeyReleaseMask);
    XSetWMProtocols(d,w,&close,1);
    if (managed) {
        XSizeHints hints = {.flags = USPosition | USSize, .x = 20, .y = 20, .width = 180, .height = 120};
        XSetWMNormalHints(d, w, &hints);
        XStoreName(d, w, "Ticket08Close");
    }
    XMapWindow(d,w);
    XSync(d,False);
    if (managed) {
        printf("%lu\n", w);
        fflush(stdout);
        for (;;) {
            XEvent event;
            XNextEvent(d, &event);
            if (event.type == ClientMessage && (Atom)event.xclient.data.l[0] == close) break;
        }
        puts("closed");
        XCloseDisplay(d);
        return 0;
    }
    if (getchar() == EOF) return 4;
    XWarpPointer(d,None,w,0,0,0,0,41,45);
    Window rr,child;
    int rx,ry,x,y;
    unsigned int mask;
    if (!XQueryPointer(d,w,&rr,&child,&rx,&ry,&x,&y,&mask)) return 3;
    printf("warp %d %d %d %d\n",rx,ry,x,y);
    fflush(stdout);
    for (;;) {
        XEvent e;
        XNextEvent(d,&e);
        switch (e.type) {
        case KeyPress: case KeyRelease:
            printf("key %s %lu %u\n", e.type==KeyPress?"down":"up",XLookupKeysym(&e.xkey,0),e.xkey.state);
            break;
        case ButtonPress: case ButtonRelease:
            printf("button %s %u %d %d %u\n", e.type==ButtonPress?"down":"up",e.xbutton.button,
                   e.xbutton.x,e.xbutton.y,e.xbutton.state);
            break;
        case ConfigureNotify: printf("size %d %d\n",e.xconfigure.width,e.xconfigure.height); break;
        case ClientMessage:
            if (e.xclient.message_type==protocols && (Atom)e.xclient.data.l[0]==close) {
                puts("closed"); XCloseDisplay(d); return 0;
            }
        }
        fflush(stdout);
    }
}
