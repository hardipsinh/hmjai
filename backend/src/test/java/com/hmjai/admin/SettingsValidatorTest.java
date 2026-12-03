package com.hmjai.admin;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import static org.assertj.core.api.Assertions.*;

class SettingsValidatorTest {
    @TempDir Path directory;
    @Test void acceptsNativeExecutableAndVersionThreeGguf() throws Exception {
        AdminSettings settings=valid(directory,"chat.gguf");
        assertThat(new SettingsValidator().validate(settings)).isEqualTo(settings);
    }
    @Test void rejectsWrongModelMagicOrUnsupportedVersion() throws Exception {
        var settings=valid(directory,"chat.gguf");
        Files.write(Path.of(settings.chatModelPath()),"not a model".getBytes());
        assertThatThrownBy(()->new SettingsValidator().validate(settings)).isInstanceOf(IllegalArgumentException.class);
        Files.write(Path.of(settings.chatModelPath()),ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).put("GGUF".getBytes()).putInt(1).array());
        assertThatThrownBy(()->new SettingsValidator().validate(settings)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void rejectsRelativeExecutableAndUnsafeGenerationBounds() throws Exception {
        var good=valid(directory,"chat.gguf");
        for(var bad:new AdminSettings[]{
                new AdminSettings("llama-server.exe",good.chatModelPath(),"",4096,512,4,120),
                new AdminSettings(good.llamaExecutable(),good.chatModelPath(),"",511,16,4,120),
                new AdminSettings(good.llamaExecutable(),good.chatModelPath(),"",512,512,4,120),
                new AdminSettings(good.llamaExecutable(),good.chatModelPath(),"",4096,512,33,120),
                new AdminSettings(good.llamaExecutable(),good.chatModelPath(),"",4096,512,4,601)}) {
            assertThatThrownBy(()->new SettingsValidator().validate(bad)).isInstanceOf(IllegalArgumentException.class);
        }
    }
    @Test void executableMustHaveExpectedNameAndMzHeader() throws Exception {
        var good=valid(directory,"chat.gguf");
        Files.write(Path.of(good.llamaExecutable()),"shell script".getBytes());
        assertThatThrownBy(()->new SettingsValidator().validate(good)).isInstanceOf(IllegalArgumentException.class);
        Path other=directory.resolve("other.exe");Files.write(other,new byte[]{'M','Z'});
        assertThatThrownBy(()->new SettingsValidator().validate(new AdminSettings(other.toString(),good.chatModelPath(),"",4096,512,4,120)))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void embeddingMustActuallyBeBgeSmallEnglishWith384Dimensions() throws Exception {
        var good=valid(directory,"chat.gguf");
        Path embedding=directory.resolve("embeddings.gguf");
        var settings=new AdminSettings(good.llamaExecutable(),good.chatModelPath(),embedding.toString(),4096,512,4,120);
        Files.write(embedding,embedding("Bge Small En v1.5",384));
        assertThat(new SettingsValidator().validate(settings)).isEqualTo(settings);
        Files.write(embedding,embedding("Different model",384));
        assertThatThrownBy(()->new SettingsValidator().validate(settings)).isInstanceOf(IllegalArgumentException.class);
        Files.write(embedding,embedding("Bge Small En v1.5",768));
        assertThatThrownBy(()->new SettingsValidator().validate(settings)).isInstanceOf(IllegalArgumentException.class);
    }
    private static byte[] embedding(String name,int dimensions) throws Exception {
        var bytes=new ByteArrayOutputStream();var data=new DataOutputStream(bytes);
        data.writeBytes("GGUF");data.writeInt(Integer.reverseBytes(3));data.writeLong(0);data.writeLong(Long.reverseBytes(3));
        string(data,"general.name");data.writeInt(Integer.reverseBytes(8));string(data,name);
        string(data,"general.architecture");data.writeInt(Integer.reverseBytes(8));string(data,"bert");
        string(data,"bert.embedding_length");data.writeInt(Integer.reverseBytes(4));data.writeInt(Integer.reverseBytes(dimensions));
        return bytes.toByteArray();
    }
    private static void string(DataOutputStream data,String value) throws Exception {
        byte[] bytes=value.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        data.writeLong(Long.reverseBytes(bytes.length));data.write(bytes);
    }
    static AdminSettings valid(Path directory,String model) throws Exception {
        Path executable=directory.resolve("llama-server.exe");Files.write(executable,new byte[]{'M','Z',0,0});
        Path chat=directory.resolve(model);
        Files.write(chat,ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).put("GGUF".getBytes()).putInt(3).putInt(42).array());
        return new AdminSettings(executable.toString(),chat.toString(),"",4096,512,8,120);
    }
}
