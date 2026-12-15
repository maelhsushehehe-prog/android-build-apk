package com.nexion.launcher.update;

/**
 * Representa um arquivo individual do array "files" do version.json.
 *
 * Exemplo de entrada no JSON:
 * {
 *   "path": "test/update.txt",
 *   "url":  "https://raw.githubusercontent.com/.../update.txt"
 * }
 *
 * O campo "path" é relativo ao diretório de dados do aplicativo.
 * Caminhos com ".." ou absolutos são rejeitados antes do download.
 */
public class UpdateFileEntry {

    private final String path;
    private final String url;

    public UpdateFileEntry(String path, String url) {
        this.path = path;
        this.url  = url;
    }

    public String getPath() { return path; }
    public String getUrl()  { return url;  }

    /**
     * Valida se o caminho é seguro.
     * Rejeita: caminhos absolutos, sequências "../" e strings vazias.
     */
    public boolean isSafe() {
        if (path == null || path.trim().isEmpty()) return false;
        if (path.startsWith("/"))                  return false;
        if (path.contains("../"))                  return false;
        if (path.contains("..\\"))                 return false;
        if (url  == null || url.trim().isEmpty())  return false;
        return true;
    }

    @Override
    public String toString() {
        return "UpdateFileEntry{path='" + path + "', url='" + url + "'}";
    }
}
