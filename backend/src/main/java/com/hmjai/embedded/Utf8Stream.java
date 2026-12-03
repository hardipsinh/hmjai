package com.hmjai.embedded;

import java.nio.*;
import java.nio.charset.*;

/** Token pieces may split a multi-byte code point. Never expose partial UTF-8 to clients. */
final class Utf8Stream {
  private final CharsetDecoder decoder=StandardCharsets.UTF_8.newDecoder()
      .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT);
  private byte[] pending=new byte[0];
  String accept(byte[] bytes,boolean end) {
    ByteBuffer input=ByteBuffer.allocate(pending.length+bytes.length).put(pending).put(bytes).flip();
    CharBuffer output=CharBuffer.allocate(input.remaining()+4);
    var result=decoder.decode(input,output,end);
    if(result.isError()) throw new IllegalStateException("Native model produced invalid UTF-8");
    pending=new byte[input.remaining()];input.get(pending);
    if(end) {
      var flushed=decoder.flush(output);
      if(flushed.isError()) throw new IllegalStateException("Invalid UTF-8 ending");
    }
    return output.flip().toString();
  }
}
