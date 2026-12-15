package javax.lang.model

/**
 * Stub javax.lang.model.SourceVersion for ECJ/R8 running on Android ART.
 */
enum class SourceVersion {
    RELEASE_0,
    RELEASE_1,
    RELEASE_2,
    RELEASE_3,
    RELEASE_4,
    RELEASE_5,
    RELEASE_6,
    RELEASE_7,
    RELEASE_8,
    RELEASE_9,
    RELEASE_10,
    RELEASE_11,
    RELEASE_12,
    RELEASE_13,
    RELEASE_14,
    RELEASE_15,
    RELEASE_16,
    RELEASE_17;

    companion object {
        @JvmStatic
        fun latest(): SourceVersion = RELEASE_17

        @JvmStatic
        fun latestSupported(): SourceVersion = RELEASE_17

        @JvmStatic
        fun isIdentifier(name: String): Boolean {
            if (name.isEmpty()) return false
            if (isKeyword(name)) return false
            if (!Character.isJavaIdentifierStart(name[0])) return false
            for (i in 1 until name.length) {
                if (!Character.isJavaIdentifierPart(name[i])) return false
            }
            return true
        }

        @JvmStatic
        fun isKeyword(name: String): Boolean = name in KEYWORDS

        @JvmStatic
        fun isName(name: String): Boolean {
            return isIdentifier(name) || isKeyword(name) || name in LITERALS
        }

        private val KEYWORDS = setOf(
            "abstract", "assert", "boolean", "break", "byte", "case", "catch",
            "char", "class", "const", "continue", "default", "do", "double",
            "else", "enum", "extends", "final", "finally", "float", "for",
            "goto", "if", "implements", "import", "instanceof", "int",
            "interface", "long", "native", "new", "package", "private",
            "protected", "public", "return", "short", "static", "strictfp",
            "super", "switch", "synchronized", "this", "throw", "throws",
            "transient", "try", "void", "volatile", "while", "_"
        )

        private val LITERALS = setOf("true", "false", "null")
    }
}
