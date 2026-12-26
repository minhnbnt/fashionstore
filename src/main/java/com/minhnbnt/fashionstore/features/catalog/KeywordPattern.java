package com.minhnbnt.fashionstore.features.catalog;

import java.text.Normalizer;
import java.util.regex.Pattern;

/**
 * Mẫu so khớp một từ khóa cấm, chịu được các kiểu lách: bỏ dấu, chèn ký tự ("h.à.n.g"), giãn chữ ("h à n g"),
 * viết liền, lặp chữ ("fakeee") và thay chữ bằng số/ký hiệu ("f@ke").
 *
 * <p>Chữ được so ở dạng không dấu, sau đó mới xét dấu. Chỉ chấp nhận khi dấu giữ đúng hoặc bị bỏ hết, để
 * "hàng giả" không bắt nhầm "hàng giá rẻ" hay "hàng gia dụng".
 */
final class KeywordPattern {

    /** Từ quá ngắn mà nới lỏng thì dễ trùng ngẫu nhiên, nên chỉ so khớp thường. */
    private static final int MIN_LENGTH_FOR_EVASION = 3;

    private static final int MAX_EXTRA_REPEATS = 4;

    private static final String NOT_AFTER_WORD = "(?<![\\p{L}\\p{N}])";

    private static final String NOT_BEFORE_WORD = "(?![\\p{L}\\p{N}])";

    private static final String WORD_GAP = "(?:\\s{1,3}|[^\\p{L}\\p{N}\\s]{1,3})";

    private static final String OPTIONAL_WORD_GAP = "(?:\\s{1,3}|[^\\p{L}\\p{N}\\s]{0,3})";

    private static final String INSERTED_SYMBOLS = "[^\\p{L}\\p{N}\\s]{0,3}";

    private static final String SPACED_LETTERS = "[^\\p{L}\\p{N}]{1,3}";

    private final FoldedText keyword;

    private final boolean singleWord;

    private final Pattern plain;

    private final Pattern search;

    private KeywordPattern(FoldedText keyword) {
        this.keyword = keyword;
        singleWord = keyword.letters().chars().noneMatch(Character::isWhitespace);

        var plainRegex = plainRegex(keyword.letters());
        plain = Pattern.compile(plainRegex);

        var searchRegex = plainRegex;
        if (canBeEvaded(keyword.letters())) {
            searchRegex = plainRegex
                + "|" + evasionRegex(keyword.letters(), INSERTED_SYMBOLS, OPTIONAL_WORD_GAP)
                + "|" + evasionRegex(keyword.letters(), SPACED_LETTERS, SPACED_LETTERS);
        }
        search = Pattern.compile(NOT_AFTER_WORD + "(?:" + searchRegex + ")" + NOT_BEFORE_WORD);
    }

    static KeywordPattern of(String keyword) {
        return new KeywordPattern(FoldedText.of(keyword.strip()));
    }

    boolean matches(FoldedText text) {
        if (keyword.letters().isBlank()) {
            return false;
        }

        var matcher = search.matcher(text.letters());
        var from = 0;
        while (from <= text.letters().length() && matcher.find(from)) {
            if (accepts(text, matcher.start(), matcher.end())) {
                return true;
            }
            from = matcher.start() + 1;
        }
        return false;
    }

    private boolean accepts(FoldedText text, int start, int end) {
        // Cố tình chèn ký tự/biến dạng chữ đã đủ đáng ngờ, không xét dấu nữa.
        if (!plain.matcher(text.letters().substring(start, end)).matches()) {
            return true;
        }

        var keywordMarks = keyword.allMarks();
        if (keywordMarks.isEmpty()) {
            return true;
        }

        var foundMarks = text.marksBetween(start, end);
        if (foundMarks.equals(keywordMarks)) {
            return true;
        }
        if (!foundMarks.isEmpty()) {
            return false;
        }

        // Từ đơn không dấu trong câu có dấu thường là từ khác ("giả" và "gia đình").
        return !singleWord || text.allMarks().isEmpty();
    }

    private static boolean canBeEvaded(String letters) {
        var length = 0;
        for (var i = 0; i < letters.length(); i++) {
            var c = letters.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                length++;
            } else if (!Character.isWhitespace(c)) {
                return false;
            }
        }
        return length >= MIN_LENGTH_FOR_EVASION;
    }

    private static String plainRegex(String letters) {
        var regex = new StringBuilder();
        for (var i = 0; i < letters.length(); i++) {
            var c = letters.charAt(i);
            if (!Character.isWhitespace(c)) {
                regex.append(Pattern.quote(String.valueOf(c)));
            } else if (i > 0 && !Character.isWhitespace(letters.charAt(i - 1))) {
                regex.append(WORD_GAP);
            }
        }
        return regex.toString();
    }

    /**
     * Các chữ giống nhau đứng liền được gộp thành một nhóm lặp, để regex không phải thử nhiều cách chia.
     */
    private static String evasionRegex(String letters, String letterGap, String wordGap) {
        var regex = new StringBuilder();
        var gap = "";
        var i = 0;
        while (i < letters.length()) {
            var c = letters.charAt(i);
            if (Character.isWhitespace(c)) {
                gap = wordGap;
                i++;
                continue;
            }

            var runEnd = i + 1;
            while (runEnd < letters.length() && letters.charAt(runEnd) == c) {
                runEnd++;
            }
            var minRepeats = runEnd - i - 1;
            var letter = lookalikes(c);
            regex.append(gap)
                .append(letter)
                .append("(?:").append(letterGap).append(letter).append(")")
                .append("{").append(minRepeats).append(",").append(minRepeats + MAX_EXTRA_REPEATS).append("}");
            gap = letterGap;
            i = runEnd;
        }
        return regex.toString();
    }

    private static String lookalikes(char c) {
        return switch (c) {
            case 'a' -> "[a4@]";
            case 'e' -> "[e3]";
            case 'i' -> "[i1]";
            case 'o' -> "[o0]";
            case 's' -> "[s5$]";
            default -> Pattern.quote(String.valueOf(c));
        };
    }

    /**
     * Chuỗi chữ thường không dấu, kèm dấu đã tách ra của từng vị trí.
     */
    static final class FoldedText {

        private final String letters;

        private final String[] marks;

        private FoldedText(String letters, String[] marks) {
            this.letters = letters;
            this.marks = marks;
        }

        /**
         * NFKD đưa chữ kiểu lạ (fullwidth, in đậm toán học) về chữ thường; ký tự vô hình bị bỏ.
         */
        static FoldedText of(String raw) {
            var decomposed = Normalizer.normalize(raw, Normalizer.Form.NFKD);
            var letters = new StringBuilder(decomposed.length());
            var marks = new String[decomposed.length()];

            for (var i = 0; i < decomposed.length(); i++) {
                var c = Character.toLowerCase(decomposed.charAt(i));
                var type = Character.getType(c);
                if (type == Character.FORMAT) {
                    continue;
                }
                if (type == Character.NON_SPACING_MARK) {
                    if (!letters.isEmpty()) {
                        marks[letters.length() - 1] += c;
                    }
                    continue;
                }

                var mark = "";
                if (c == 'đ') {
                    c = 'd';
                    mark = "đ";
                }
                marks[letters.length()] = mark;
                letters.append(c);
            }

            return new FoldedText(letters.toString(), marks);
        }

        String letters() {
            return letters;
        }

        String allMarks() {
            return marksBetween(0, letters.length());
        }

        String marksBetween(int start, int end) {
            var found = new StringBuilder();
            for (var i = start; i < end; i++) {
                found.append(marks[i]);
            }
            return found.toString();
        }
    }
}
