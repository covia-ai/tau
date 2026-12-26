package tau;

import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import covia.exception.InvalidInputException;

/**
 * A {@code mailto:} link an agent asks to open ({@link DesktopOperations}):
 * who the email is to, and at most a subject and a body. Any other field, such
 * as a copy or an attachment, is refused. The link is written again from
 * what was read, so the mail app is given only what the card shows.
 */
record MailLink(List<String> to, String subject, String body) {

	static final String SCHEME = "mailto:";
	static final int MAX_TO = 10;
	/** A plain address: no name, quotes or comment, which mail apps read in different ways. */
	private static final Pattern ADDRESS = Pattern.compile("[A-Za-z0-9_+-][A-Za-z0-9._+-]{0,63}@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+");

	/** Reads {@code url}, which begins {@link #SCHEME}, and refuses it when the owner couldn't check it. */
	static MailLink of(String url) {
		String rest = url.substring(SCHEME.length());
		if (rest.indexOf('#') >= 0) throw new InvalidInputException("A mailto link has no # part. Write one in the subject or body as %23");
		int q = rest.indexOf('?');
		List<String> to = new ArrayList<>();
		for (String a : ((q < 0) ? rest : rest.substring(0, q)).split(",", -1)) {
			String address = decoded(a);
			if (!ADDRESS.matcher(address).matches()) {
				throw new InvalidInputException("A mailto link starts with who it is to, as plain addresses such as ana@example.org, with commas between");
			}
			to.add(address);
		}
		if (to.size() > MAX_TO) throw new InvalidInputException("A mailto link may be to at most " + MAX_TO + " addresses");
		String subject = null, body = null;
		for (String field : (q < 0 || q == rest.length() - 1) ? new String[0] : rest.substring(q + 1).split("&", -1)) {
			int eq = field.indexOf('=');
			String name = ((eq < 0) ? field : field.substring(0, eq)).toLowerCase(Locale.ROOT);
			String value = DesktopOperations.copyable(decoded((eq < 0) ? "" : field.substring(eq + 1)));
			if (name.equals("subject") && subject == null && value.indexOf('\n') < 0) subject = value;
			else if (name.equals("body") && body == null) body = value;
			else throw new InvalidInputException("A mailto link may set one subject, on one line, and one body, and nothing else");
		}
		MailLink mail = new MailLink(List.copyOf(to), subject, body);
		DesktopOperations.noKey(mail.words(), "url");
		return mail;
	}

	/** The link the mail app is given. */
	URI link() {
		StringBuilder sb = new StringBuilder(SCHEME).append(String.join(",", to.stream().map(MailLink::encoded).toList()));
		if (subject != null) sb.append("?subject=").append(encoded(subject));
		if (body != null) sb.append(subject == null ? '?' : '&').append("body=").append(encoded(body.replace("\n", "\r\n")));
		return URI.create(sb.toString());
	}

	/** What the card shows: the whole link, then what it says once read. */
	String words() {
		StringBuilder sb = new StringBuilder(link().toString()).append("\n\nTo: ").append(String.join(", ", to));
		if (subject != null) sb.append("\nSubject: ").append(subject);
		if (body != null) sb.append("\n\n").append(body);
		return sb.toString();
	}

	private static String decoded(String s) {
		var out = new java.io.ByteArrayOutputStream();
		byte[] in = s.getBytes(StandardCharsets.UTF_8);
		for (int i = 0; i < in.length; i++) {
			if (in[i] != '%') {
				out.write(in[i]);
				continue;
			}
			int hi = (i + 2 <= in.length - 1) ? Character.digit(in[i + 1], 16) : -1, lo = (hi < 0) ? -1 : Character.digit(in[i + 2], 16);
			if (lo < 0) throw new InvalidInputException("A % in a mailto link starts a code such as %20. Write a % itself as %25");
			out.write(hi * 16 + lo);
			i += 2;
		}
		try {
			return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(out.toByteArray())).toString();
		} catch (CharacterCodingException e) {
			throw new InvalidInputException("The codes in that mailto link are not text");
		}
	}

	/** Every character but letters, digits and a few marks as a code, so nothing in it means anything to what opens it. */
	private static String encoded(String s) {
		StringBuilder sb = new StringBuilder();
		for (byte b : s.getBytes(StandardCharsets.UTF_8)) {
			char c = (char) (b & 0xff);
			if (c < 0x80 && (Character.isLetterOrDigit(c) || "-._@".indexOf(c) >= 0)) sb.append(c);
			else sb.append('%').append(String.format(Locale.ROOT, "%02X", (int) c));
		}
		return sb.toString();
	}
}
