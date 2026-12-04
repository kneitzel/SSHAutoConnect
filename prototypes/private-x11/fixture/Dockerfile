FROM debian:bookworm-slim@sha256:e67eeead736ff7bbe258ef088bff683635c561b1fcfefad0806c1df4ab49ce0e AS transport
RUN apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends openssh-server xauth gcc libc6-dev libx11-dev libxau-dev libx11-xcb-dev x11-utils x11-apps xterm && rm -rf /var/lib/apt/lists/* /etc/ssh/ssh_host_* && mkdir -p /run/sshd
RUN useradd -m -s /bin/sh alice && useradd -m -s /bin/sh bob && useradd -m -s /bin/sh denied && useradd -m -s /bin/sh interactive
COPY probe.c /tmp/probe.c
RUN cc -Wall -Werror -o /usr/local/bin/display-probe /tmp/probe.c -lX11 -lXau
COPY start /usr/local/bin/start-fixture
ENTRYPOINT ["/bin/sh", "/usr/local/bin/start-fixture"]
COPY shared-client.c /tmp/shared-client.c
RUN cc -Wall -Werror -o /usr/local/bin/shared-client /tmp/shared-client.c -lX11 -lX11-xcb -lxcb
COPY ui-events.c /tmp/ui-events.c
RUN cc -Wall -Werror -o /usr/local/bin/ui-events /tmp/ui-events.c -lX11
COPY rootless-client.c /tmp/rootless-client.c
RUN cc -Wall -Werror -o /usr/local/bin/rootless-client /tmp/rootless-client.c -lX11

FROM transport AS extensions
RUN apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
    dbus-daemon fonts-dejavu-core libxext-dev qterminal twm xclip zenity && rm -rf /var/lib/apt/lists/*
COPY security-probe.c /tmp/security-probe.c
RUN cc -Wall -Werror -o /usr/local/bin/security-probe /tmp/security-probe.c -lX11 -lXext
COPY desktop-probe.sh /usr/local/bin/desktop-probe

FROM transport AS rootless
RUN apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
    libgtk-3-dev fonts-dejavu-core g++ qtbase5-dev && rm -rf /var/lib/apt/lists/*
COPY rootless-gtk.c popup-gtk.c popup-qt.cpp /tmp/
RUN cc -Wall -Werror -o /usr/local/bin/rootless-gtk /tmp/rootless-gtk.c $(pkg-config --cflags --libs gtk+-3.0)
RUN cc -Wall -Werror -o /usr/local/bin/popup-gtk /tmp/popup-gtk.c $(pkg-config --cflags --libs gtk+-3.0)
RUN c++ -fPIC -Wall -Werror -o /usr/local/bin/popup-qt /tmp/popup-qt.cpp $(pkg-config --cflags --libs Qt5Widgets)

FROM transport
