package com.abdownloadmanager.desktop.plugin

import com.abdownloadmanager.resources.Res
import ir.amirab.util.compose.StringSource
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.compose.asStringSourceWithARgs
import org.mozilla.javascript.CompilerEnvirons
import org.mozilla.javascript.Context
import org.mozilla.javascript.Parser
import org.mozilla.javascript.ast.ArrayLiteral
import org.mozilla.javascript.ast.Assignment
import org.mozilla.javascript.ast.AstNode
import org.mozilla.javascript.ast.ExpressionStatement
import org.mozilla.javascript.ast.FunctionCall
import org.mozilla.javascript.ast.FunctionNode
import org.mozilla.javascript.ast.Name
import org.mozilla.javascript.ast.NodeVisitor
import org.mozilla.javascript.ast.ObjectLiteral
import org.mozilla.javascript.ast.ObjectProperty
import org.mozilla.javascript.ast.PropertyGet
import org.mozilla.javascript.ast.TryStatement
import org.mozilla.javascript.ast.VariableDeclaration
import org.mozilla.javascript.ast.VariableInitializer
import java.nio.ByteBuffer
import java.security.MessageDigest

enum class PluginPermission(val id: String, val functions: List<String> = emptyList()) {
    Resolve("resolve"),
    Expand("expand"),
    Credentials("credentials"),
    Completed("completed"),
    Checksum("checksum", listOf("fileHash")),
    Files("files", listOf("fileText")),
    Downloads("downloads", listOf("add")),
    Network("network", listOf("http")),
    Storage("storage", listOf("load", "save")),
}

class PluginScan(
    val undeclared: List<String>,
    val functions: Set<String>,
)

private val hooks = listOf(PluginPermission.Resolve, PluginPermission.Expand, PluginPermission.Completed).map { it.id }
private val globalNames = listOf("this", "globalThis")
private val unsafeText = Regex("[\\p{Z}\\p{C}]+")

fun String.clean(): String = take(500).replace(unsafeText, " ").trim()

private fun AstNode?.boundNames(): List<String> {
    return when (this) {
        is Name -> listOf(identifier)
        is ObjectLiteral -> elements.flatMap { (it as? ObjectProperty)?.value.boundNames() }
        is ArrayLiteral -> elements.flatMap { it.boundNames() }
        is Assignment -> left.boundNames()
        else -> emptyList()
    }
}

fun scanPlugin(source: String, declared: Collection<String>): PluginScan {
    val called = HashSet<String>()
    val defined = HashSet<String>()
    val root = Parser(CompilerEnvirons().apply { languageVersion = Context.VERSION_ES6 }).parse(source, null, 1)
    root.visit(object : NodeVisitor {
        override fun visit(node: AstNode): Boolean {
            when (node) {
                is FunctionCall -> (node.target as? Name)?.let { called += it.identifier }
                is VariableInitializer -> defined += node.target.boundNames()
                is FunctionNode -> {
                    defined += node.params.flatMap { it.boundNames() } + listOfNotNull(node.functionName?.identifier)
                    node.defaultParams?.filterIsInstance<AstNode>()?.forEach { it.visit(this) }
                }

                is TryStatement -> {
                    node.tryBlock.visit(this)
                    node.catchClauses.forEach { clause ->
                        defined += clause.varName.boundNames()
                        listOfNotNull(clause.varName, clause.catchCondition, clause.body).forEach { it.visit(this) }
                    }
                    node.finallyBlock?.visit(this)
                    return false
                }
            }
            return true
        }
    })
    val functions = root.flatMap { node ->
        when (node) {
            is FunctionNode -> listOfNotNull(node.functionName?.identifier)
            is VariableDeclaration -> node.variables.flatMap { it.target.boundNames() }
            is ExpressionStatement -> (node.expression as? Assignment)?.left.let { target ->
                val global = (target as? PropertyGet)?.takeIf { it.target.toSource() in globalNames }
                target.boundNames() + listOfNotNull(global?.property?.identifier)
            }

            else -> emptyList()
        }
    }
    return PluginScan(
        undeclared = PluginPermission.entries
            .filter { permission -> permission.id !in declared && permission.functions.any { it in called && it !in defined } }
            .map { it.id },
        functions = functions.toSet(),
    )
}

fun PluginManifest.notes(functions: Set<String>): List<StringSource> {
    val needs = listOfNotNull(
        Res.string.settings_plugin_note_files.takeIf {
            (PluginPermission.Checksum.id in permissions || PluginPermission.Files.id in permissions) &&
                PluginPermission.Completed.id !in permissions
        },
        Res.string.settings_plugin_note_credentials.takeIf {
            PluginPermission.Credentials.id in permissions && PluginPermission.Resolve.id !in permissions &&
                PluginPermission.Expand.id !in permissions
        },
        Res.string.settings_plugin_note_network.takeIf { (PluginPermission.Network.id in permissions) != hosts.isNotEmpty() },
    )
    return hooks.filter { it in permissions && it !in functions }.map {
        Res.string.settings_plugin_note_hook_missing.asStringSourceWithARgs(
            Res.string.settings_plugin_note_hook_missing_createArgs(hook = it)
        )
    } + hooks.filter { it !in permissions && it in functions }.map {
        Res.string.settings_plugin_note_hook_unused.asStringSourceWithARgs(
            Res.string.settings_plugin_note_hook_unused_createArgs(hook = it)
        )
    } + needs.map { it.asStringSource() }
}

fun fingerprintOf(manifest: ByteArray, script: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256")
    digest.update(ByteBuffer.allocate(Int.SIZE_BYTES).putInt(manifest.size).array())
    digest.update(manifest)
    digest.update(script)
    return digest.digest().joinToString("") { "%02x".format(it) }
}
