package com.hmjai.admin;

import java.io.DataInputStream;
import java.io.BufferedInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/** Reads bounded GGUF metadata without loading tensor weights or executing any model content. */
final class GgufMetadata {
    private static final long LIMIT=16*1024*1024;
    static Map<String,Object> read(Path path) throws IOException {
        try(var input=new DataInputStream(new BufferedInputStream(new BudgetInput(Files.newInputStream(path)),64*1024))) {
            byte[] magic=input.readNBytes(4);
            if(!java.util.Arrays.equals(magic,new byte[]{'G','G','U','F'})) throw new IOException("Invalid GGUF magic");
            int version=integer(input);
            if(version!=2 && version!=3) throw new IOException("Unsupported GGUF version");
            input.readLong(); // Tensor count; tensors follow metadata and are never read here.
            long count=Long.reverseBytes(input.readLong());
            if(count<0 || count>10000) throw new IOException("GGUF metadata entry limit exceeded");
            Map<String,Object> found=new HashMap<>();
            for(long i=0;i<count;i++) {
                String key=string(input,1024);
                Object value=value(input,integer(input),0);
                if(key.equals("general.name") || key.equals("general.architecture") || key.equals("general.file_type") || key.equals("bert.embedding_length")) found.put(key,value);
            }
            return found;
        }
    }
    private static Object value(DataInputStream input,int type,int depth) throws IOException {
        return switch(type) {
            case 0 -> (long)input.readUnsignedByte();
            case 1 -> (long)input.readByte();
            case 2 -> (long)Short.toUnsignedInt(Short.reverseBytes(input.readShort()));
            case 3 -> (long)Short.reverseBytes(input.readShort());
            case 4 -> Integer.toUnsignedLong(integer(input));
            case 5 -> (long)integer(input);
            case 6 -> { input.readInt();yield null; }
            case 7 -> { input.readByte();yield null; }
            case 8 -> string(input,1_048_576);
            case 9 -> {
                if(depth>=2) throw new IOException("GGUF nested array limit exceeded");
                int elementType=integer(input);
                long size=Long.reverseBytes(input.readLong());
                if(size<0 || size>1_000_000) throw new IOException("GGUF array limit exceeded");
                for(long i=0;i<size;i++) value(input,elementType,depth+1);
                yield null;
            }
            case 10,11 -> Long.reverseBytes(input.readLong());
            case 12 -> { input.readLong();yield null; }
            default -> throw new IOException("Unknown GGUF metadata value type");
        };
    }
    private static int integer(DataInputStream input) throws IOException { return Integer.reverseBytes(input.readInt()); }
    private static String string(DataInputStream input,int maximum) throws IOException {
        long length=Long.reverseBytes(input.readLong());
        if(length<0 || length>maximum) throw new IOException("GGUF string limit exceeded");
        byte[] bytes=new byte[(int)length];input.readFully(bytes);
        return new String(bytes,StandardCharsets.UTF_8);
    }
    private static final class BudgetInput extends FilterInputStream {
        private long count;
        BudgetInput(InputStream source) { super(source); }
        @Override public int read() throws IOException {
            if(count>=LIMIT) throw new IOException("GGUF metadata byte limit exceeded");
            int value=in.read();if(value>=0) count++;return value;
        }
        @Override public int read(byte[] bytes,int offset,int length) throws IOException {
            if(count>=LIMIT) throw new IOException("GGUF metadata byte limit exceeded");
            int result=in.read(bytes,offset,(int)Math.min(length,LIMIT-count));
            if(result>0) count+=result;return result;
        }
    }
}
