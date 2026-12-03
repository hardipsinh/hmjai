package com.hmjai.admin;

public record AdminSettings(String llamaExecutable,String chatModelPath,String embeddingModelPath,
                            int contextSize,int maxTokens,int threads,int requestTimeoutSeconds,
                            String runtimeMode,String nativeLibraryDirectory,int promptThreads,
                            String computeBackend,int gpuLayers,String gpuDevice) {
    public AdminSettings(String executable,String chat,String embedding,int context,int tokens,int threads,int timeout,
                         String runtimeMode,String nativeLibraryDirectory,int promptThreads) {
        this(executable,chat,embedding,context,tokens,threads,timeout,runtimeMode,nativeLibraryDirectory,promptThreads,"CPU",0,"");
    }
    public AdminSettings(String executable,String chat,String embedding,int context,int tokens,int threads,int timeout,
                         String runtimeMode,String nativeLibraryDirectory) {
        this(executable,chat,embedding,context,tokens,threads,timeout,runtimeMode,nativeLibraryDirectory,threads);
    }
    public AdminSettings(String executable,String chat,String embedding,int context,int tokens,int threads,int timeout) {
        this(executable,chat,embedding,context,tokens,threads,timeout,"SERVER","");
    }
    public AdminSettings {
        if(promptThreads==0) promptThreads=threads; // Older persisted JSON has no separate prompt setting.
        llamaExecutable=llamaExecutable==null?"":llamaExecutable.strip();
        chatModelPath=chatModelPath==null?"":chatModelPath.strip();
        embeddingModelPath=embeddingModelPath==null?"":embeddingModelPath.strip();
        runtimeMode=runtimeMode==null?"SERVER":runtimeMode.strip();
        nativeLibraryDirectory=nativeLibraryDirectory==null?"":nativeLibraryDirectory.strip();
        computeBackend=computeBackend==null?"CPU":computeBackend.strip();
        gpuDevice=gpuDevice==null?"":gpuDevice.strip();
    }
}
