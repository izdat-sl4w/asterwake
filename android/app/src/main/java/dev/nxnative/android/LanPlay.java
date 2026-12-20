package dev.nxnative.android;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.InputType;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Opt-in LAN / local wireless play over Wi-Fi, Ethernet or Tailscale: DM_NETWORK=lan plus optional DM_LAN_PEERS.
 * The host side is hle_net_backend.c (real UDP/TCP sockets, broadcast fanout to the peers) and hle_ldn.c (nn::ldn over the
 * ldn_mitm LAN protocol). Applied at the game's next start, before the user's environment lines (which win).
 */
final class LanPlay {
    private LanPlay() {}

    private static SharedPreferences p(Context c) { return Prefs.of(c); }
    private static String k(String key, String id) { return Prefs.gameKey("lan_" + key, id); }

    static boolean enabled(Context c, String id) { return p(c).getBoolean(k("play", id), false); }
    static String peersRaw(Context c, String id) { return p(c).getString(k("peers", id), ""); }

    /** A canonical IPv4 literal, or null when the text is not a usable unicast IPv4 address. */
    static String ipv4(String s) {
        if (s == null) return null;
        String[] parts = s.trim().split("\\.", -1);
        if (parts.length != 4) return null;
        int[] o = new int[4];
        for (int i = 0; i < 4; i++) {
            String part = parts[i];
            if (part.isEmpty() || part.length() > 3) return null;
            int v = 0;
            for (int j = 0; j < part.length(); j++) {
                char ch = part.charAt(j);
                if (ch < '0' || ch > '9') return null;
                v = v * 10 + (ch - '0');
            }
            if (v > 255) return null;
            o[i] = v;
        }
        if (o[0] == 0 || o[0] == 255 || o[0] >= 224) return null;   // unspecified, broadcast, multicast/reserved
        return o[0] + "." + o[1] + "." + o[2] + "." + o[3];
    }

    /** Comma, semicolon or space separated IPv4 peers; an empty list for blank text, null when an entry is invalid. */
    static List<String> parsePeers(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        for (String token : raw.trim().split("[,;\\s]+")) {
            if (token.isEmpty()) continue;
            String norm = ipv4(token);
            if (norm == null) return null;
            if (!out.contains(norm)) out.add(norm);
        }
        return out;
    }

    /** Environment lines for the game process (empty when LAN play is off). */
    static List<String> env(Context c, String id) {
        if (!enabled(c, id)) return Collections.emptyList();
        List<String> out = new ArrayList<>();
        out.add("DM_NETWORK=lan");
        List<String> peers = parsePeers(peersRaw(c, id));
        if (peers != null && !peers.isEmpty()) out.add("DM_LAN_PEERS=" + String.join(",", peers));
        return out;
    }

    static String label(Context c, String id) {
        if (!enabled(c, id)) return Tx.s(R.string.game_off);
        List<String> peers = parsePeers(peersRaw(c, id));
        int n = peers == null ? 0 : peers.size();
        return n == 0 ? Tx.s(R.string.game_on) : n == 1 ? Tx.s(R.string.game_lan_play_on_peer) : Tx.s(R.string.game_lan_play_on_peers, n);
    }

    static String note(Context c, String id) {
        if (!enabled(c, id)) return null;
        List<String> peers = parsePeers(peersRaw(c, id));
        return "LAN play: on" + (peers == null || peers.isEmpty() ? " (broadcast discovery)" : " (peers: " + String.join(", ", peers) + ")");
    }

    /** This device's up non-loopback IPv4 addresses (Wi-Fi, Ethernet, Tailscale/VPN), one "interface: address" per line. */
    static String localAddresses() {
        StringBuilder out = new StringBuilder();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress ia : Collections.list(ni.getInetAddresses())) {
                    if (ia instanceof Inet4Address && !ia.isLoopbackAddress()) {
                        if (out.length() > 0) out.append('\n');
                        out.append(ni.getName()).append(": ").append(ia.getHostAddress());
                    }
                }
            }
        } catch (SocketException ignored) { }
        return out.toString();
    }

    static void dialog(MainActivity a, Game g, Runnable done) {
        String id = g.titleId;
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(Ui.small(a, Tx.s(R.string.game_lan_play_intro)));
        String addrs = localAddresses();
        if (!addrs.isEmpty()) {
            TextView where = Ui.body(a, Tx.s(R.string.game_lan_play_local, addrs));
            where.setTextIsSelectable(true);
            Ui.add(box, where, 8);
        }
        CheckBox on = new CheckBox(a);
        on.setText(Tx.s(R.string.game_lan_play_enable));
        on.setChecked(enabled(a, id));
        Ui.add(box, on, 8);
        EditText peers = new EditText(a);
        peers.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        peers.setSingleLine(true);
        peers.setHint(Tx.s(R.string.game_lan_play_peers_hint));
        peers.setText(peersRaw(a, id));
        Ui.add(box, peers, 8);
        box.addView(Ui.small(a, Tx.s(R.string.game_lan_play_note)));
        AlertDialog d = Ui.sheet(a, Tx.s(R.string.game_lan_play), box)
                .setPositiveButton(Tx.s(R.string.game_save), null)
                .setNegativeButton(Tx.s(R.string.common_cancel), null).create();
        d.setOnShowListener(ignored -> d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            List<String> parsed = parsePeers(peers.getText().toString());
            if (parsed == null) { peers.setError(Tx.s(R.string.game_lan_play_invalid_peer)); peers.requestFocus(); return; }
            boolean saved = p(a).edit()
                    .putBoolean(k("play", id), on.isChecked())
                    .putString(k("peers", id), String.join(", ", parsed))
                    .commit();
            if (!saved) { Toast.makeText(a, Tx.s(R.string.game_could_not_save_link_play), Toast.LENGTH_LONG).show(); return; }
            d.dismiss();
            done.run();
        }));
        d.show();
    }
}
