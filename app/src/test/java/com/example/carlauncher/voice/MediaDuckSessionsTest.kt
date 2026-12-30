package com.example.carlauncher.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaDuckSessionsTest {

    private val audioDump = """
        players:
          ID:95 -- type:android.media.AudioTrack -- u/pid:1000/6826 -- state:idle -- attr:AudioAttributes: usage=USAGE_MEDIA content=CONTENT_TYPE_MUSIC flags=0x800 tags= bundle=null
          ID:4031 -- type:android.media.AudioTrack -- u/pid:10117/5439 -- state:started -- attr:AudioAttributes: usage=USAGE_MEDIA content=CONTENT_TYPE_MUSIC flags=0xA00 tags= bundle=null
          ID:4799 -- type:android.media.MediaPlayer -- u/pid:10133/29136 -- state:started -- attr:AudioAttributes: usage=USAGE_MEDIA content=CONTENT_TYPE_SPEECH flags=0x800 tags= bundle=null
          ID:5001 -- type:android.media.AudioTrack -- u/pid:10126/999 -- state:started -- attr:AudioAttributes: usage=USAGE_MEDIA content=CONTENT_TYPE_MUSIC flags=0x800 tags= bundle=null
    """.trimIndent()

    private val flingerDump = """
          2 Tracks of which 2 are active
            Type     Id Active Client Session Port Id S  Flags   Format Chn mask  SRate ST Usg CT
            L       666    yes   5439    4017     647 P  0x401 00000001 00000003  44100  3   1  2
                    668    yes  29136    4753     649 T  0x600 00000001 00000001  16000  3   1  1
                    667     no   5439    4016     648 P  0x401 00000001 00000003  44100  3   1  2
                    669    yes    999    5000       1 P  0x401 00000001 00000003  44100  3   1  2
    """.trimIndent()

    @Test
    fun onlyStartedMusicPidIsSelected() {
        assertEquals(setOf(5439, 999), MediaDuckSessions.startedMusicPids(audioDump))
    }

    @Test
    fun onlyActiveMusicSessionOfStartedMusicPlayerIsReturned() {
        val pids = MediaDuckSessions.startedMusicPids(audioDump)
        assertEquals(
            setOf(4017),
            MediaDuckSessions.activeMusicSessions(flingerDump, pids, excludePids = setOf(999))
        )
    }

    @Test
    fun speechTrackIsNeverTreatedAsMusic() {
        val pids = setOf(29136)
        assertEquals(emptySet<Int>(), MediaDuckSessions.activeMusicSessions(flingerDump, pids))
    }

    @Test
    fun emptyOrUnrelatedDumpReturnsEmpty() {
        assertEquals(emptySet<Int>(), MediaDuckSessions.startedMusicPids(""))
        assertEquals(emptySet<Int>(), MediaDuckSessions.activeMusicSessions("", setOf(5439)))
    }
}