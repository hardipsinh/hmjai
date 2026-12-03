package com.hmjai.admin;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import static org.assertj.core.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class ModelCatalogTest {
    @TempDir Path temporary;

    @Test void discoversChatEmbeddingAndInvalidModelsWithoutRecursion() throws Exception {
        Path root=Files.createDirectory(temporary.resolve("models"));
        Path nested=Files.createDirectory(root.resolve("nested"));
        gguf(root.resolve("qwen.GGUF"),Map.of("general.architecture","qwen3","general.file_type",15L));
        gguf(root.resolve("bge.gguf"),Map.of("general.architecture","bert","general.name","BGE Small En v1.5","bert.embedding_length",384L));
        gguf(root.resolve("bert.gguf"),Map.of("general.architecture","bert","general.name","Other","bert.embedding_length",384L));
        gguf(root.resolve("unknown.gguf"),Map.of("general.architecture","unrecognized","general.file_type",999L));
        Files.writeString(root.resolve("broken.gguf"),"invalid");
        Files.writeString(root.resolve("notes.txt"),"ignore");
        gguf(nested.resolve("hidden.gguf"),Map.of("general.architecture","qwen3"));
        var result=new ModelCatalog(root.toString()).list(null);
        assertThat(result.roots()).containsExactly(root.toRealPath().toString());
        assertThat(result.directory()).isEqualTo(root.toRealPath().toString());
        assertThat(result.parent()).isNull();
        assertThat(result.directories()).extracting(ModelCatalog.Directory::name).containsExactly("nested");
        assertThat(result.models()).extracting(ModelCatalog.Model::name).containsExactly("bert.gguf","bge.gguf","broken.gguf","qwen.GGUF","unknown.gguf");
        var chat=result.models().stream().filter(model->model.name().equals("qwen.GGUF")).findFirst().orElseThrow();
        assertThat(chat.role()).isEqualTo("CHAT");
        assertThat(chat.quantization()).isEqualTo("Q4_K_M");
        assertThat(chat.path()).isEqualTo(root.resolve("qwen.GGUF").toRealPath().toString());
        assertThat(chat.sizeBytes()).isEqualTo(Files.size(Path.of(chat.path())));
        assertThat(chat.error()).isNull();
        assertThat(result.models().stream().filter(model->model.name().equals("bge.gguf")).findFirst().orElseThrow().role()).isEqualTo("EMBEDDING");
        assertThat(result.models().stream().filter(model->model.name().equals("bert.gguf")).findFirst().orElseThrow().role()).isEqualTo("UNSUPPORTED");
        assertThat(result.models().stream().filter(model->model.name().equals("broken.gguf")).findFirst().orElseThrow().error()).isNotBlank();
        assertThat(result.models().stream().filter(model->model.name().equals("unknown.gguf")).findFirst().orElseThrow().quantization()).isEqualTo("Unknown (999)");
        assertThat(result.truncated()).isFalse();
        assertThat(new ModelCatalog(root.toString()).list(nested.toString()).parent()).isEqualTo(root.toRealPath().toString());
    }

    @Test void rejectsOutsideRelativeTraversalAndFilePaths() throws Exception {
        Path root=Files.createDirectory(temporary.resolve("models"));
        Files.createDirectory(root.resolve("child"));
        Path outside=Files.createDirectory(temporary.resolve("models-sibling"));
        Path model=root.resolve("chat.gguf");gguf(model,Map.of("general.architecture","qwen3"));
        var catalog=new ModelCatalog(root.toString());
        for(String path:new String[]{outside.toString(),"relative",root.resolve("child").resolve("..").toString(),model.toString()})
            assertThatThrownBy(()->catalog.list(path)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void rejectsSymlinkEscapesAndDoesNotExposeLinkedModels() throws Exception {
        Path root=Files.createDirectory(temporary.resolve("models"));
        Path outside=Files.createDirectory(temporary.resolve("outside"));
        Path model=outside.resolve("secret.gguf");gguf(model,Map.of("general.architecture","qwen3"));
        try {
            Files.createSymbolicLink(root.resolve("escaped"),outside);
            Files.createSymbolicLink(root.resolve("secret.gguf"),model);
        } catch(Exception unavailable) { assumeTrue(false,"Symbolic links unavailable: "+unavailable.getMessage()); }
        var catalog=new ModelCatalog(root.toString());
        assertThatThrownBy(()->catalog.list(root.resolve("escaped").toString())).isInstanceOf(IllegalArgumentException.class);
        assertThat(catalog.list(null).directories()).isEmpty();
        assertThat(catalog.list(null).models()).isEmpty();
    }

    @Test void capsScannedEntriesAndSupportsMultipleExplicitRoots() throws Exception {
        Path root=Files.createDirectory(temporary.resolve("models"));
        Path second=Files.createDirectory(temporary.resolve("second"));
        for(int index=0;index<501;index++) Files.createDirectory(root.resolve("dir"+index));
        var catalog=new ModelCatalog(root+";"+second);
        var result=catalog.list(null);
        assertThat(result.directories()).hasSize(500);
        assertThat(result.truncated()).isTrue();
        assertThat(result.roots()).containsExactly(root.toRealPath().toString(),second.toRealPath().toString());
        assertThat(catalog.list(second.toString()).parent()).isNull();
    }

    @Test void rejectsWindowsJunctionEscapesWithoutSymlinkPrivileges() throws Exception {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"));
        Path root=Files.createDirectory(temporary.resolve("models"));
        Path outside=Files.createDirectory(temporary.resolve("outside"));
        Path junction=root.resolve("escaped");
        var process=new ProcessBuilder("cmd.exe","/c","mklink","/J",junction.toString(),outside.toString())
                .redirectErrorStream(true).start();
        String output=new String(process.getInputStream().readAllBytes(),StandardCharsets.UTF_8);
        assumeTrue(process.waitFor()==0,"Cannot create junction: "+output);
        try {
            var catalog=new ModelCatalog(root.toString());
            assertThatThrownBy(()->catalog.list(junction.toString())).isInstanceOf(IllegalArgumentException.class);
            assertThat(catalog.list(null).directories()).isEmpty();
        } finally { Files.deleteIfExists(junction); }
    }

    @Test void readsFileTypeAndRejectsOversizedMetadataBeforeAllocating() throws Exception {
        Path file=temporary.resolve("metadata.gguf");
        gguf(file,Map.of("general.file_type",15L));
        assertThat(GgufMetadata.read(file)).containsEntry("general.file_type",15L);
        try(var out=new DataOutputStream(Files.newOutputStream(file))) {
            out.writeBytes("GGUF");out.writeInt(Integer.reverseBytes(3));out.writeLong(0);out.writeLong(Long.reverseBytes(1));
            out.writeLong(Long.reverseBytes(1025));
        }
        assertThatThrownBy(()->GgufMetadata.read(file)).isInstanceOf(java.io.IOException.class).hasMessageContaining("string limit");
    }

    static void gguf(Path path,Map<String,Object> metadata) throws Exception {
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
        out.writeBytes("GGUF");out.writeInt(Integer.reverseBytes(3));out.writeLong(0);out.writeLong(Long.reverseBytes(metadata.size()));
        for(var entry:metadata.entrySet()) {
            string(out,entry.getKey());
            if(entry.getValue() instanceof String value) { out.writeInt(Integer.reverseBytes(8));string(out,value); }
            else { out.writeInt(Integer.reverseBytes(4));out.writeInt(Integer.reverseBytes(((Number)entry.getValue()).intValue())); }
        }
        Files.write(path,bytes.toByteArray());
    }
    private static void string(DataOutputStream out,String value) throws Exception {
        byte[] bytes=value.getBytes(StandardCharsets.UTF_8);out.writeLong(Long.reverseBytes(bytes.length));out.write(bytes);
    }
}
