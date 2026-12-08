package com.scancamera.app.onvif

import org.w3c.dom.Element
import org.w3c.dom.Node
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Tiny namespace-aware XML tree. Lookups use local names only, because ONVIF
 * devices use every prefix imaginable. Works on Android and the plain JVM.
 */
class XNode(
    val name: String,
    val ns: String?,
    val attrs: Map<String, String>,
    val children: List<XNode>,
    val text: String,
) {
    fun child(name: String): XNode? = children.firstOrNull { it.name == name }
    fun childrenNamed(name: String): List<XNode> = children.filter { it.name == name }

    /** First descendant (depth-first, including self) with this local name. */
    fun find(name: String): XNode? {
        if (this.name == name) return this
        for (c in children) c.find(name)?.let { return it }
        return null
    }

    fun findAll(name: String): List<XNode> {
        val out = ArrayList<XNode>()
        fun walk(n: XNode) {
            if (n.name == name) out += n
            n.children.forEach(::walk)
        }
        walk(this)
        return out
    }

    /** Follow a path of direct-child local names. */
    fun path(vararg names: String): XNode? {
        var cur: XNode? = this
        for (n in names) cur = cur?.child(n) ?: return null
        return cur
    }

    fun textAt(vararg names: String): String? = path(*names)?.text?.takeIf { it.isNotEmpty() }
    fun attr(name: String): String? = attrs[name]
}

object Xml {

    fun parse(xml: String): XNode {
        val f = DocumentBuilderFactory.newInstance()
        f.isNamespaceAware = true
        // Harden against XXE; some platforms do not support every feature.
        listOf(
            "http://apache.org/xml/features/disallow-doctype-decl" to true,
            "http://xml.org/sax/features/external-general-entities" to false,
            "http://xml.org/sax/features/external-parameter-entities" to false,
        ).forEach { (k, v) -> runCatching { f.setFeature(k, v) } }
        runCatching { f.isExpandEntityReferences = false }
        val doc = f.newDocumentBuilder().parse(xml.byteInputStream(Charsets.UTF_8))
        return convert(doc.documentElement)
    }

    private fun convert(e: Element): XNode {
        val attrs = LinkedHashMap<String, String>()
        val a = e.attributes
        for (i in 0 until a.length) {
            val n = a.item(i)
            if (n.nodeName == "xmlns" || n.nodeName.startsWith("xmlns:")) continue
            attrs[n.localName ?: n.nodeName] = n.nodeValue
        }
        val kids = ArrayList<XNode>()
        val sb = StringBuilder()
        val list = e.childNodes
        for (i in 0 until list.length) {
            val n = list.item(i)
            when (n.nodeType) {
                Node.ELEMENT_NODE -> kids += convert(n as Element)
                Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> sb.append(n.nodeValue)
            }
        }
        return XNode(e.localName ?: e.nodeName, e.namespaceURI, attrs, kids, sb.toString().trim())
    }

    fun esc(s: String): String = buildString(s.length) {
        for (c in s) when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&apos;")
            else -> append(c)
        }
    }

    /**
     * Serialize a node back to XML, emitting [elementName] (prefix:local) for the
     * root and a local namespace declaration on every element, so it can be pasted
     * into any SOAP body without depending on ancestor declarations.
     */
    fun serialize(node: XNode, rootName: String? = null): String {
        val sb = StringBuilder()
        val prefixes = HashMap<String, String>()
        fun prefixFor(ns: String?): String? {
            if (ns.isNullOrEmpty()) return null
            return prefixes.getOrPut(ns) { "n${prefixes.size}" }
        }
        fun write(n: XNode, nameOverride: String?) {
            val p = prefixFor(n.ns)
            val qname = nameOverride ?: if (p != null) "$p:${n.name}" else n.name
            sb.append('<').append(qname)
            if (nameOverride == null && p != null) sb.append(" xmlns:").append(p).append("=\"").append(esc(n.ns!!)).append('"')
            n.attrs.forEach { (k, v) -> sb.append(' ').append(k).append("=\"").append(esc(v)).append('"') }
            if (n.children.isEmpty() && n.text.isEmpty()) {
                sb.append("/>")
                return
            }
            sb.append('>')
            if (n.children.isEmpty()) sb.append(esc(n.text)) else n.children.forEach { write(it, null) }
            sb.append("</").append(qname).append('>')
        }
        write(node, rootName)
        return sb.toString()
    }

    /** Return a copy of [node] with the text at [path] replaced (path must exist). */
    fun withText(node: XNode, path: List<String>, value: String): XNode {
        if (path.isEmpty()) return XNode(node.name, node.ns, node.attrs, emptyList(), value)
        var replaced = false
        val kids = node.children.map {
            if (!replaced && it.name == path[0]) {
                replaced = true
                withText(it, path.drop(1), value)
            } else it
        }
        return XNode(node.name, node.ns, node.attrs, kids, node.text)
    }
}
