package com.scancamera.app

import com.scancamera.app.rtsp.RtspProbe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RtspProbeTest {
    private val ok: (String, ByteArray) -> Unit = { _, _ -> }
    private val bad: (String, ByteArray) -> Unit = { _, _ -> throw ArrayIndexOutOfBoundsException() }

    private val h265 = "v=0\r\ns=x\r\nm=video 0 RTP/AVP 96\r\na=rtpmap:96 H265/90000\r\n" +
        "a=fmtp:96 sprop-vps=QAEMAf//AWAAAAMAAAMAAAMAAAMAlqwJ; sprop-sps=QgEBAWAAAAMAAAMAAAMAAAMAlqAFAgFx8uIVsoSA; sprop-pps=RAHA8vA8kA==\r\n"

    @Test fun goodSdpPasses() = assertNull(RtspProbe.media3Problem(h265, ok))

    @Test fun h265SpsThatCrashesMedia3GoesToVlc() = assertNotNull(RtspProbe.media3Problem(h265, bad))

    @Test fun h264WithoutFmtpGoesToVlc() {
        val sdp = "v=0\nm=video 0 RTP/AVP 96\na=rtpmap:96 H264/90000\nm=audio 0 RTP/AVP 8\na=rtpmap:8 PCMA/8000\n"
        assertEquals("H.264 without sprop-parameter-sets", RtspProbe.media3Problem(sdp, ok))
    }

    @Test fun h264WithSpsPasses() {
        val sdp = "v=0\nm=video 0 RTP/AVP 96\na=rtpmap:96 H264/90000\na=fmtp:96 packetization-mode=1;sprop-parameter-sets=Z00AKpWoHgCJ+WEAAAMAAQAAAwAyEA==,aO48gA==\n"
        assertNull(RtspProbe.media3Problem(sdp, ok))
    }
}
