# SPDX-License-Identifier: AGPL-3.0-only
"""A session-manager peer on a private D-Bus; never calls logind or changes sleep settings."""

import queue
import selectors
import subprocess
import sys
import threading

from gi.repository import Gio, GLib


MANAGER = "org.gnome.SessionManager"
LOCATION = "/org/gnome/SessionManager"
LOOP = GLib.MainLoop()
EVENTS = queue.Queue()
REQUESTS = {}
ERRORS = []
PENDING = []


def handle_method(_bus, sender, _path, _interface, _method, parameters, invocation):
    app_id, window, reason, flags = parameters.unpack()
    if (app_id, window, flags) != ("io.github.cernunos.slimdeo", 0, 8):
        EVENTS.put(("unexpected", parameters.unpack()))
        invocation.return_dbus_error(MANAGER + ".InvalidArguments", "Expected an idle-only request")
    elif reason == "denied":
        EVENTS.put(("denied", reason))
        invocation.return_dbus_error(MANAGER + ".Denied", "Test policy denied the request")
    elif reason == "no reply":
        # Keep the invocation without replying until the client gives up.
        PENDING.append(invocation)
        EVENTS.put(("no reply", reason))
    else:
        REQUESTS[sender] = reason
        EVENTS.put(("acquired", reason))
        invocation.return_value(GLib.Variant("(u)", (1,)))


def ownership_changed(_connection, _sender, _path, _interface, _signal, parameters):
    name, previous, current = parameters.unpack()
    if previous and not current and name in REQUESTS:
        EVENTS.put(("released", REQUESTS.pop(name)))


def expect(kind, reason):
    observed = EVENTS.get(timeout=5)
    if observed != (kind, reason):
        raise AssertionError(f"Expected {(kind, reason)}, got {observed}")
    print(f"{kind}: {reason}", flush=True)


def expect_line(child, expected):
    with selectors.DefaultSelector() as selector:
        selector.register(child.stdout, selectors.EVENT_READ)
        if not selector.select(timeout=6):
            raise TimeoutError(f"Child did not report {expected}")
    observed = child.stdout.readline().strip()
    if observed != expected:
        raise AssertionError(f"Expected {expected}, got {observed}")


def run():
    command = sys.argv[1:]
    try:
        # Release of the explicit request is verified while its JVM is still alive.
        with subprocess.Popen(command + ["closed normally"], text=True,
                              stdin=subprocess.PIPE, stdout=subprocess.PIPE) as child:
            try:
                expect_line(child, "accepted")
                expect("acquired", "closed normally")
                child.stdin.write("x")
                child.stdin.flush()
                expect_line(child, "closed")
                expect("released", "closed normally")
                if child.poll() is not None:
                    raise AssertionError("The live JVM should outlast its request")
                child.stdin.close()
                if child.wait(timeout=5) != 0:
                    raise AssertionError("Worker failed after releasing its request")
            finally:
                if child.poll() is None:
                    child.kill()

        # When killed, only the real session bus can release this request.
        with subprocess.Popen(command + ["forced exit"], text=True,
                              stdin=subprocess.PIPE, stdout=subprocess.PIPE) as child:
            try:
                expect_line(child, "accepted")
                expect("acquired", "forced exit")
            finally:
                child.kill()
                child.wait(timeout=5)
            expect("released", "forced exit")

        for reason in ("denied", "no reply"):
            refused = subprocess.run(command + [reason], text=True, capture_output=True, timeout=6, check=True)
            if refused.stdout.strip() != "unavailable":
                raise AssertionError(f"Unexpected result: {refused.stdout!r} {refused.stderr!r}")
            expect(reason, reason)
    except Exception as error:
        ERRORS.append(error)
    finally:
        GLib.idle_add(LOOP.quit)


XML = f"""
<node><interface name="{MANAGER}">
<method name="Inhibit">
  <arg name="app_id" direction="in" type="s"/>
  <arg name="window" direction="in" type="u"/>
  <arg name="reason" direction="in" type="s"/>
  <arg name="flags" direction="in" type="u"/>
  <arg name="cookie" direction="out" type="u"/>
</method>
</interface></node>
"""
bus = Gio.bus_get_sync(Gio.BusType.SESSION)
bus.register_object(LOCATION, Gio.DBusNodeInfo.new_for_xml(XML).interfaces[0], handle_method, None, None)
bus.signal_subscribe("org.freedesktop.DBus", "org.freedesktop.DBus", "NameOwnerChanged",
                     "/org/freedesktop/DBus", None, Gio.DBusSignalFlags.NONE, ownership_changed)
Gio.bus_own_name_on_connection(bus, MANAGER, Gio.BusNameOwnerFlags.NONE,
                               lambda *_: threading.Thread(target=run, daemon=True).start(), None)
LOOP.run()
if ERRORS:
    raise ERRORS[0]
