package com.hmjai.admin;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Nonrecursive, metadata-only discovery inside explicitly configured server model roots. */
@Component
public class ModelCatalog {
    private static final int MAX_ENTRIES=500;
    private static final Set<String> CHAT_ARCHITECTURES=Set.of(
            "llama","qwen2","qwen2moe","qwen3","qwen3moe","gemma","gemma2","gemma3",
            "phi2","phi3","phimoe","deepseek","deepseek2","starcoder2","gptneox","gpt2",
            "olmo","olmo2","internlm2","command-r","falcon","mpt","dbrx","exaone","granite","granitemoe");
    private final List<Path> approvedRoots;

    public ModelCatalog(@Value("${HMJAI_MODEL_ROOTS:D:/Development/models/hmjai}") String roots) {
        var configured=new ArrayList<Path>();
        for(String value:roots.split(";")) {
            if(value.isBlank()) continue;
            Path root=Path.of(value.trim());
            if(!root.isAbsolute()) throw new IllegalArgumentException("Configured model roots must be absolute paths");
            root=root.normalize();
            try { root=root.toRealPath(); } catch(IOException unavailable) { /* An offline root can become available later. */ }
            if(!configured.contains(root)) configured.add(root);
        }
        if(configured.isEmpty()) throw new IllegalArgumentException("At least one model root must be configured");
        approvedRoots=List.copyOf(configured);
    }

    public Catalog list(String requestedDirectory) {
        Path directory=resolveDirectory(requestedDirectory);
        Path containingRoot=approvedRoots.stream().filter(directory::startsWith).findFirst().orElseThrow();
        var directories=new ArrayList<Directory>();
        var models=new ArrayList<Model>();
        boolean truncated=false;
        try(var entries=Files.newDirectoryStream(directory)) {
            int inspected=0;
            for(Path entry:entries) {
                if(inspected++>=MAX_ENTRIES) { truncated=true;break; }
                Path canonical;
                try { canonical=entry.toRealPath(); } catch(IOException unreadable) { continue; }
                // A link or junction must never turn an approved directory into arbitrary filesystem access.
                if(!canonical.startsWith(containingRoot)) continue;
                String name=entry.getFileName().toString();
                if(Files.isDirectory(canonical)) directories.add(new Directory(name,canonical.toString()));
                else if(name.toLowerCase(Locale.ROOT).endsWith(".gguf") && Files.isRegularFile(canonical))
                    models.add(describe(name,canonical));
            }
        } catch(IOException | java.nio.file.DirectoryIteratorException unreadable) {
            throw new IllegalArgumentException("Cannot browse configured model directory",unreadable);
        }
        directories.sort(Comparator.comparing(Directory::name,String.CASE_INSENSITIVE_ORDER));
        models.sort(Comparator.comparing(Model::name,String.CASE_INSENSITIVE_ORDER));
        Path parent=directory.getParent();
        return new Catalog(approvedRoots.stream().map(Path::toString).toList(),directory.toString(),
                parent!=null && parent.startsWith(containingRoot)?parent.toString():null,
                List.copyOf(directories),List.copyOf(models),truncated);
    }

    private Path resolveDirectory(String requested) {
        Path path;
        if(requested==null || requested.isBlank()) {
            path=approvedRoots.stream().filter(Files::isDirectory).findFirst()
                    .orElseThrow(()->new IllegalArgumentException("No configured model directory is available"));
        } else {
            if(requested.length()>4096) throw new IllegalArgumentException("Model directory path is too long");
            try { path=Path.of(requested); }
            catch(InvalidPathException invalid) { throw new IllegalArgumentException("Invalid model directory path",invalid); }
            if(!path.isAbsolute()) throw new IllegalArgumentException("Model directory must be absolute");
            for(Path segment:path) if(segment.toString().equals(".."))
                throw new IllegalArgumentException("Model directory traversal is not allowed");
        }
        try {
            Path canonical=path.toRealPath();
            if(approvedRoots.stream().noneMatch(canonical::startsWith) || !Files.isDirectory(canonical) || !Files.isReadable(canonical))
                throw new IllegalArgumentException("Model directory must be within a configured root");
            return canonical;
        } catch(IOException unavailable) { throw new IllegalArgumentException("Model directory is unavailable",unavailable); }
    }

    private static Model describe(String name,Path file) {
        long size=0;
        try {
            size=Files.size(file);
            Map<String,Object> metadata=GgufMetadata.read(file);
            String architecture=metadata.get("general.architecture") instanceof String value?value:"Unknown";
            String role="UNSUPPORTED";
            String error="Unsupported model architecture or embedding model";
            String modelName=metadata.get("general.name") instanceof String value?value:"";
            String normalizedName=modelName.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]","");
            if(architecture.equals("bert") && normalizedName.equals("bgesmallenv15")
                    && metadata.get("bert.embedding_length") instanceof Number dimensions && dimensions.longValue()==384) {
                role="EMBEDDING";error=null;
            } else if(CHAT_ARCHITECTURES.contains(architecture)) { role="CHAT";error=null; }
            return new Model(name,file.toString(),size,architecture,quantization(metadata.get("general.file_type")),role,error);
        } catch(IOException invalid) {
            String detail=invalid.getMessage();
            return new Model(name,file.toString(),size,"Unknown","Unknown","UNSUPPORTED",
                    detail==null?"Invalid or truncated GGUF metadata":detail);
        }
    }

    private static String quantization(Object value) {
        if(!(value instanceof Number number)) return "Unknown";
        long type=number.longValue();
        // Unknown and future file types remain displayable without guessing their quantization.
        if(type<0 || type>Integer.MAX_VALUE) return "Unknown ("+type+")";
        return switch((int)type) {
            case 0 -> "F32";case 1 -> "F16";case 2 -> "Q4_0";case 3 -> "Q4_1";
            case 7 -> "Q8_0";case 8 -> "Q5_0";case 9 -> "Q5_1";
            case 10 -> "Q2_K";case 11 -> "Q3_K_S";case 12 -> "Q3_K_M";case 13 -> "Q3_K_L";
            case 14 -> "Q4_K_S";case 15 -> "Q4_K_M";case 16 -> "Q5_K_S";case 17 -> "Q5_K_M";case 18 -> "Q6_K";
            case 32 -> "BF16";
            default -> "Unknown ("+type+")";
        };
    }

    public record Catalog(List<String> roots,String directory,String parent,List<Directory> directories,List<Model> models,boolean truncated) {}
    public record Directory(String name,String path) {}
    public record Model(String name,String path,long sizeBytes,String architecture,String quantization,String role,String error) {}
}
