package io.github.haradasn.tenko;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** {@code owner/name} で表すリポジトリ。 */
public record Repository(String owner, String name) {

    private static final Pattern FORM = Pattern.compile("([A-Za-z0-9-]+)/([A-Za-z0-9._-]+)");

    /** @throws IllegalArgumentException {@code owner/name} の形でないとき */
    public static Repository parse(String text) {
        Matcher matcher = FORM.matcher(text);
        if (!matcher.matches() || matcher.group(2).matches("\\.{1,2}")) {
            throw new IllegalArgumentException("リポジトリは owner/name の形で書きます: \"%s\"".formatted(text));
        }
        return new Repository(matcher.group(1), matcher.group(2));
    }

    @Override
    public String toString() {
        return owner + "/" + name;
    }
}
