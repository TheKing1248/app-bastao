package br.com.bastao

import org.junit.Assert.assertEquals
import org.junit.Test

class VerificationCodeTest {
    private val line = "UFDXB    901 025000195597*BBC5" // linha real do bastão

    @Test fun codigoDaLinhaReal() {
        assertEquals("BBC5", VerificationCode.compute("UFDXB    901 025000195597*"))
        assertEquals(Verification.VALID, VerificationCode.check(line))
        assertEquals(Verification.VALID, VerificationCode.check(line.replace("BBC5", "bbc5")))
    }

    @Test fun qualquerDigitoTrocadoERecusado() {
        for (i in line.indices.filter { line[it].isDigit() }) {
            for (d in '0'..'9') {
                if (d == line[i]) continue
                val wrong = line.replaceRange(i, i + 1, d.toString())
                assertEquals(wrong, Verification.INVALID, VerificationCode.check(wrong))
            }
        }
    }

    @Test fun linhaCortadaERecusada() {
        for (n in "UFDXB".length until line.length) {
            assertEquals(Verification.INVALID, VerificationCode.check(line.take(n)))
        }
    }

    @Test fun outrosBastoesNaoMandamCodigo() =
        assertEquals(Verification.NOT_SENT, VerificationCode.check("985 155000012939"))
}
