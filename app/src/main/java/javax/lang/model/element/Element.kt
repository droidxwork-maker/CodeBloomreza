package javax.lang.model.element

interface Element {
    fun getSimpleName(): Name
    fun getEnclosingElement(): Element?
}

enum class ElementKind {
    PACKAGE, ENUM, CLASS, ANNOTATION_TYPE, INTERFACE,
    ENUM_CONSTANT, FIELD, METHOD, CONSTRUCTOR,
    PARAMETER, LOCAL_VARIABLE, EXCEPTION_PARAMETER,
    TYPE_PARAMETER, STATIC_INIT, INSTANCE_INIT, OTHER
}
