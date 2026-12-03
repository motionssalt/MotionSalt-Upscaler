package com.motionsalt.core

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class RangeResumeTest {
    @Test fun appendMatchesAfterRestart(){
        val data=ByteArray(4000){(it%251).toByte()};val file=File.createTempFile("msu-test",".part")
        try {
            file.writeBytes(data.copyOfRange(0,1200))
            assertTrue(RangeResume.append(206,file.length(),4000,"bytes 1200-3999/4000"))
            file.appendBytes(data.copyOfRange(1200,4000));RangeResume.verify(file.length(),4000)
            assertArrayEquals(data,file.readBytes())
            assertFalse(RangeResume.append(200,1200,4000,null))
            assertTrue(runCatching{RangeResume.append(206,1200,4000,"bytes 1300-3999/4000")}.isFailure)
        }finally{file.delete()}
    }
}
