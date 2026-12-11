package tau.connections;

import java.util.concurrent.TimeUnit;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.prim.CVMBool;
import convex.core.data.prim.CVMLong;
import convex.core.lang.RT;
import covia.grid.Venue;

/**
 * The non-secret record Tau keeps for each connected platform, at
 * {@code w/connections/<platform>} in the owner's workspace: the one host its
 * secret belongs to, the site's address for a site-based platform (which its
 * skill reads), and how the last Test went, so the card says who it is
 * connected as after a relaunch. Never a token. Written and read as the owner.
 */
public final class Records {

	/** A platform's record; {@code ok} and {@code account} are from the last Test, null before one. */
	public record Record(String host, String baseUrl, Boolean ok, String account, Long tested) {
	}

	private static final long TIMEOUT_SECONDS = 10;

	private Records() {
	}

	/** Writes {@code p}'s record: its {@code host}, the site's address when it has one, and {@code last} when there is one. */
	public static void write(Venue owner, Platform p, String host, PlatformTest.Result last) throws Exception {
		AMap<AString, ACell> value = Maps.of("host", host);
		if (p.siteBased()) value = value.assoc(Strings.create("baseUrl"), Strings.create("https://" + host));
		if (last != null && last.outcome() != PlatformTest.Outcome.NOT_CONNECTED) {
			value = value.assoc(Strings.create("ok"), CVMBool.create(last.ok()))
				.assoc(Strings.create("tested"), CVMLong.create(System.currentTimeMillis()));
			if (last.account() != null) value = value.assoc(Strings.create("account"), Strings.create(last.account()));
		}
		owner.run("v/ops/covia/write", Maps.of("path", p.recordPath(), "value", value))
			.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
	}

	/** {@code p}'s record, or null when there is none. */
	public static Record read(Venue owner, Platform p) throws Exception {
		ACell got = RT.getIn(owner.run("v/ops/covia/read", Maps.of("path", p.recordPath()))
			.get(TIMEOUT_SECONDS, TimeUnit.SECONDS), "value");
		if (!(got instanceof AMap<?, ?>)) return null;
		ACell ok = RT.getIn(got, "ok");
		ACell tested = RT.getIn(got, "tested");
		return new Record(str(got, "host"), str(got, "baseUrl"), (ok instanceof CVMBool b) ? b.booleanValue() : null,
			str(got, "account"), (tested instanceof CVMLong l) ? l.longValue() : null);
	}

	/** Removes {@code p}'s record, if there is one. */
	public static void delete(Venue owner, Platform p) throws Exception {
		if (read(owner, p) == null) return;
		owner.run("v/ops/covia/delete", Maps.of("path", p.recordPath())).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
	}

	/** The site host in {@code record} (its baseUrl's, else its host), checked against the platform's suffix; null when there is none or it doesn't fit. */
	public static String siteHost(Platform p, Record record) {
		if (record == null || !p.siteBased()) return null;
		// The address the skill sends to is the baseUrl, so that is what is tested.
		String h = record.host();
		if (record.baseUrl() != null) {
			try {
				java.net.URI u = java.net.URI.create(record.baseUrl());
				if (!"https".equals(u.getScheme()) || u.getPort() != -1 || u.getRawUserInfo() != null) return null;
				h = u.getHost();
			} catch (IllegalArgumentException e) {
				return null;
			}
		}
		return p.allowsHost(h) ? h : null;
	}

	private static String str(ACell cell, String key) {
		ACell v = RT.getIn(cell, key);
		return (v == null) ? null : v.toString();
	}
}
