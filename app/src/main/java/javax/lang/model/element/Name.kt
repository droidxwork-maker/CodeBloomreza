package javax.lang.model.element

interface Name : CharSequence {
    fun contentEquals(cs: CharSequence): Boolean
}
