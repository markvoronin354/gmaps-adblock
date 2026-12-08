package dev.stormovar.gmapsadblock.hook

import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.dexbacked.DexBackedClassDef
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import java.util.zip.ZipFile

/**
 * Reads Maps' dex files with dexlib2, for the few patterns that depend on which register flows where
 * (what DexKit can't match). Dex files are opened one at a time as classes are asked for, and only during
 * a scan, which runs once per Maps version.
 */
class Bytecode(private val apk: String) {
    private val opcodes = Opcodes.forApi(33)
    private val dexNames: List<String> by lazy {
        ZipFile(apk).use { zip ->
            zip.entries().asSequence().map { it.name }.filter { it.matches(Regex("classes\\d*\\.dex")) }.sorted().toList()
        }
    }
    private val opened = HashMap<String, Map<String, DexBackedClassDef>>()

    private fun classesOf(dex: String): Map<String, DexBackedClassDef> = opened.getOrPut(dex) {
        val bytes = ZipFile(apk).use { zip -> zip.getInputStream(zip.getEntry(dex)).readBytes() }
        DexBackedDexFile(opcodes, bytes).classes.associateBy { it.type }
    }

    fun classDef(type: String): DexBackedClassDef? {
        opened.values.firstNotNullOfOrNull { it[type] }?.let { return it }
        for (dex in dexNames) {
            if (dex in opened) continue
            classesOf(dex)[type]?.let { return it }
        }
        return null
    }

    /** The instructions of the method with this DexKit descriptor (`Lcls;->name(params)ret`). */
    fun instructions(descriptor: String): List<Instruction>? {
        val type = descriptor.substringBefore("->")
        val def = classDef(type) ?: return null
        val method = def.methods.firstOrNull { descriptor(it.definingClass, it.name, it.parameterTypes, it.returnType) == descriptor }
        return method?.implementation?.instructions?.toList()
    }

    companion object {
        fun descriptor(definingClass: String, name: String, params: List<CharSequence>, returnType: String) =
            "$definingClass->$name(${params.joinToString("")})$returnType"

        fun descriptor(m: MethodReference) = descriptor(m.definingClass, m.name, m.parameterTypes, m.returnType)

        fun method(insn: Instruction): MethodReference? = (insn as? ReferenceInstruction)?.reference as? MethodReference

        fun registers(insn: Instruction): List<Int> = when (insn) {
            is FiveRegisterInstruction -> listOf(insn.registerC, insn.registerD, insn.registerE, insn.registerF, insn.registerG)
                .take(insn.registerCount)
            is RegisterRangeInstruction -> (insn.startRegister until insn.startRegister + insn.registerCount).toList()
            else -> emptyList()
        }

        fun isMoveResultObject(insn: Instruction, register: Int) =
            insn.opcode == Opcode.MOVE_RESULT_OBJECT && (insn as OneRegisterInstruction).registerA == register

        fun isInvokeVirtual(insn: Instruction) =
            insn.opcode == Opcode.INVOKE_VIRTUAL || insn.opcode == Opcode.INVOKE_VIRTUAL_RANGE
    }
}
