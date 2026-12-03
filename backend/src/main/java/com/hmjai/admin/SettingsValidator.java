package com.hmjai.admin;

import org.springframework.stereotype.Component;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

@Component
public class SettingsValidator {
    public AdminSettings validate(AdminSettings settings) {
        if(settings==null) throw new IllegalArgumentException("Settings are required");
        if(settings.contextSize()<512 || settings.contextSize()>32768) throw new IllegalArgumentException("Context size must be between 512 and 32768");
        if(settings.maxTokens()<16 || settings.maxTokens()>4096 || settings.maxTokens()>=settings.contextSize())
            throw new IllegalArgumentException("Maximum output tokens must be between 16 and 4096 and below context size");
        if(settings.threads()<1 || settings.threads()>32) throw new IllegalArgumentException("Threads must be between 1 and 32");
        if(settings.promptThreads()<1 || settings.promptThreads()>32) throw new IllegalArgumentException("Prompt threads must be between 1 and 32");
        if(settings.requestTimeoutSeconds()<10 || settings.requestTimeoutSeconds()>600) throw new IllegalArgumentException("Request timeout must be between 10 and 600 seconds");
        if(!settings.runtimeMode().equals("SERVER") && !settings.runtimeMode().equals("EMBEDDED"))
            throw new IllegalArgumentException("Runtime mode must be SERVER or EMBEDDED");
        if(!settings.computeBackend().equals("CPU") && !settings.computeBackend().equals("VULKAN"))
            throw new IllegalArgumentException("Compute backend must be CPU or VULKAN");
        if(settings.gpuLayers()<0 || settings.gpuLayers()>99 || (settings.computeBackend().equals("VULKAN") && settings.gpuLayers()==0))
            throw new IllegalArgumentException("GPU layers must be 1–99 for VULKAN, or 0–99 for CPU");
        if(!settings.gpuDevice().isBlank() && !settings.gpuDevice().matches("Vulkan[0-9]+"))
            throw new IllegalArgumentException("GPU device must be empty (automatic) or Vulkan followed by its device number");
        if(settings.computeBackend().equals("VULKAN")) {
            Path nativeDirectory=settings.runtimeMode().equals("EMBEDDED")?Path.of(settings.nativeLibraryDirectory()):Path.of(settings.llamaExecutable()).getParent();
            if(nativeDirectory==null || !Files.isRegularFile(nativeDirectory.resolve("ggml-vulkan.dll")))
                throw new IllegalArgumentException("VULKAN requires the pinned Vulkan runtime containing ggml-vulkan.dll");
        }
        if(settings.runtimeMode().equals("EMBEDDED")) {
            com.hmjai.embedded.LlamaNative.validateDirectory(settings.nativeLibraryDirectory());
        } else {
        Path executable=existing(settings.llamaExecutable(),"llama-server executable");
        if(!executable.getFileName().toString().equalsIgnoreCase("llama-server.exe"))
            throw new IllegalArgumentException("Executable must be named llama-server.exe");
        try(var input=Files.newInputStream(executable)) {
            byte[] header=input.readNBytes(2);
            if(header.length!=2 || header[0]!='M' || header[1]!='Z') throw new IllegalArgumentException("Executable does not have a Windows MZ header");
        } catch(IOException error) { throw new IllegalArgumentException("Cannot read llama-server executable",error); }
        }
        model(settings.chatModelPath(),"Chat model");
        if(!settings.embeddingModelPath().isBlank()) {
            model(settings.embeddingModelPath(),"Embedding model");
            try {
                var metadata=GgufMetadata.read(Path.of(settings.embeddingModelPath()));
                String name=String.valueOf(metadata.get("general.name")).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]","");
                if(!name.equals("bgesmallenv15") || !"bert".equals(metadata.get("general.architecture"))
                        || !(metadata.get("bert.embedding_length") instanceof Number dimensions) || dimensions.longValue()!=384)
                    throw new IllegalArgumentException("Embedding model must be BGE small English v1.5 (bert, 384 dimensions)");
            } catch(IOException invalid) { throw new IllegalArgumentException("Cannot validate embedding GGUF metadata: "+invalid.getMessage(),invalid); }
        }
        return settings;
    }

    private static Path existing(String value,String label) {
        if(value.isBlank() || value.length()>4096) throw new IllegalArgumentException(label+" path is missing or too long");
        Path path;
        try { path=Path.of(value); } catch(RuntimeException invalid) { throw new IllegalArgumentException(label+" path is invalid",invalid); }
        if(!path.isAbsolute() || !Files.isRegularFile(path) || !Files.isReadable(path))
            throw new IllegalArgumentException(label+" must be an existing readable absolute file path");
        return path;
    }

    private static void model(String value,String label) {
        Path path=existing(value,label);
        if(!path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".gguf"))
            throw new IllegalArgumentException(label+" must be a .gguf file");
        try(var input=Files.newInputStream(path)) {
            byte[] header=input.readNBytes(8);
            if(header.length!=8 || header[0]!='G' || header[1]!='G' || header[2]!='U' || header[3]!='F')
                throw new IllegalArgumentException(label+" does not have a GGUF header");
            int version=ByteBuffer.wrap(header,4,4).order(ByteOrder.LITTLE_ENDIAN).getInt();
            if(version!=2 && version!=3) throw new IllegalArgumentException(label+" has unsupported GGUF version "+version);
        } catch(IOException error) { throw new IllegalArgumentException("Cannot read "+label.toLowerCase(Locale.ROOT),error); }
    }
}
