package com.vitrinapos.server

import java.io.StringReader
import java.util.concurrent.ConcurrentHashMap
import javax.xml.XMLConstants
import javax.xml.transform.stream.StreamSource
import javax.xml.validation.Schema
import javax.xml.validation.SchemaFactory

/** Valida e-CF, RFCE y demás documentos con los esquemas XSD oficiales de la DGII (versión 1.0). */
object DgiiSchemas {
    private val cache = ConcurrentHashMap<String, Schema>()

    private fun schema(name: String): Schema = cache.getOrPut(name) {
        val res = DgiiSchemas::class.java.getResource("/dgii-xsd/$name.xsd") ?: error("Falta el esquema $name")
        SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI).apply {
            runCatching { setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "") }
            runCatching { setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "") }
        }.newSchema(res)
    }

    /** Esquema que le toca a un documento, por su raíz y su tipo. */
    fun schemaFor(xml: String): String? {
        val root = Regex("<([A-Za-z]+)[\\s>]").find(xml.substringAfter("?>"))?.groupValues?.get(1) ?: return null
        return when (root) {
            "ECF" -> Regex("<TipoeCF>(\\d+)</TipoeCF>").find(xml)?.groupValues?.get(1)?.let { "ecf$it" }
            "RFCE" -> "rfce"
            "ACECF" -> "acecf"
            "ARECF" -> "arecf"
            "ANECF" -> "anecf"
            else -> null
        }
    }

    /** null si el documento cumple el esquema; si no, el primer error en palabras de la DGII. */
    fun validate(xml: String): String? {
        val name = schemaFor(xml) ?: return "No se reconoce el tipo de documento"
        if (DgiiSchemas::class.java.getResource("/dgii-xsd/$name.xsd") == null) return "No hay esquema para $name"
        // Sin firmar: la firma va al final (xs:any), así que se pone una de muestra para revisar lo demás.
        val doc = if (xml.contains("<Signature")) xml else {
            val end = xml.lastIndexOf("</")
            xml.substring(0, end) + "<Signature xmlns=\"http://www.w3.org/2000/09/xmldsig#\"/>" + xml.substring(end)
        }
        return try {
            schema(name).newValidator().validate(StreamSource(StringReader(doc)))
            null
        } catch (e: org.xml.sax.SAXParseException) {
            e.message?.let { clean(it) } ?: "No cumple el esquema"
        }
    }

    /** "cvc-complex-type.2.4.a: Invalid content was found starting with element 'X'..." → texto corto. */
    private fun clean(m: String): String = m.substringAfter(": ", m).take(220)
}
