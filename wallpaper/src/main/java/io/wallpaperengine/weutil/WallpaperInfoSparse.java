package io.wallpaperengine.weutil;

import java.io.Serializable;

public final class WallpaperInfoSparse implements Serializable {
    private boolean isError;
    private boolean isLocal;
    private boolean isOfficial;
    private long lastModifiedDate;
    private String title = "";
    private String filePath = "";
    private int progress = 100;
    private String type = "";

    public String getTitle() { return title; }
    public void setTitle(String v) { title = v; }
    public String getFilePath() { return filePath; }
    public void setFilePath(String v) { filePath = v; }
    public int getProgress() { return progress; }
    public void setProgress(int v) { progress = v; }
    public String getType() { return type; }
    public void setType(String v) { type = v; }
    public long getLastModifiedDate() { return lastModifiedDate; }
    public void setLastModifiedDate(long v) { lastModifiedDate = v; }
    public boolean getIsLocal() { return isLocal; }
    public void setLocal(boolean v) { isLocal = v; }
    public boolean getIsOfficial() { return isOfficial; }
    public void setOfficial(boolean v) { isOfficial = v; }
    public boolean getIsError() { return isError; }
    public void setError(boolean v) { isError = v; }
}
