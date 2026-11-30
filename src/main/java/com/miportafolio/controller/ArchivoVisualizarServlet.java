package com.miportafolio.controller;

import com.miportafolio.dao.ArchivoDAO;
import com.miportafolio.model.Archivo;

import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.*;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * ArchivoVisualizarServlet — sirve archivos para visualización INLINE.
 *
 * GET /archivos/ver/{id} o /archivos/ver?id={id}
 *
 * Abre cualquier archivo (PDF, Word, Imágenes, Audio, Texto) directamente
 * dentro del navegador o en el visor integrado sin forzar la descarga.
 * Incluye cabeceras CORS y Content-Disposition inline para visualización óptima.
 */
@WebServlet(name = "ArchivoVisualizarServlet",
            urlPatterns = {"/archivos/ver", "/archivos/ver/*"})
public class ArchivoVisualizarServlet extends HttpServlet {

    private final ArchivoDAO archivoDAO = new ArchivoDAO();

    @Override
    protected void doOptions(HttpServletRequest req, HttpServletResponse res) {
        res.setHeader("Access-Control-Allow-Origin", "*");
        res.setHeader("Access-Control-Allow-Methods", "GET, HEAD, OPTIONS");
        res.setHeader("Access-Control-Allow-Headers", "*");
        res.setStatus(HttpServletResponse.SC_OK);
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse res)
            throws ServletException, IOException {

        res.setHeader("Access-Control-Allow-Origin", "*");
        res.setHeader("Access-Control-Allow-Methods", "GET, HEAD, OPTIONS");
        res.setHeader("Access-Control-Allow-Headers", "*");

        int id = resolverIdDesdeUrl(req);
        if (id <= 0) {
            res.sendError(HttpServletResponse.SC_BAD_REQUEST, "ID inválido");
            return;
        }

        Archivo archivo = archivoDAO.buscarPorId(id);
        if (archivo == null) {
            res.sendError(HttpServletResponse.SC_NOT_FOUND, "Archivo no encontrado");
            return;
        }

        String nombreArchivo = archivo.getNombreArchivo() != null ? archivo.getNombreArchivo() : "documento";
        String contentType   = detectarMime(nombreArchivo.toLowerCase());
        String encoded       = URLEncoder.encode(nombreArchivo, StandardCharsets.UTF_8).replace("+", "%20");

        // Configurar cabeceras universales para visualización INLINE en navegador
        // IMPORTANTE: Se fuerza siempre Content-Disposition: inline y el Content-Type exacto
        // (application/pdf, image/png, etc.) para que el PDF o imagen NUNCA se descargue a disco
        // y se visualice 100% DENTRO del modal del portafolio.
        res.setHeader("Access-Control-Allow-Origin", "*");
        res.setHeader("Access-Control-Allow-Methods", "GET, HEAD, OPTIONS");
        res.setHeader("Access-Control-Allow-Headers", "*");
        res.setHeader("Content-Disposition", "inline; filename=\"" + nombreArchivo + "\"; filename*=UTF-8''" + encoded);
        res.setHeader("X-Content-Type-Options", "nosniff");
        res.setHeader("Cache-Control", "public, max-age=86400");
        res.setContentType(contentType);

        // 1. Obtener flujo de datos (desde Supabase Storage o desde disco local)
        InputStream in = null;

        if (archivo.getUrlArchivo() != null && archivo.getUrlArchivo().startsWith("http")) {
            try {
                java.net.URL url = new java.net.URI(archivo.getUrlArchivo()).toURL();
                java.net.URLConnection conn = url.openConnection();
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(20000);
                in = conn.getInputStream();
                long len = conn.getContentLengthLong();
                if (len > 0) res.setContentLengthLong(len);
            } catch (Exception e) {
                System.err.println("[VISOR] Error al obtener desde Supabase HTTP: " + e.getMessage());
            }
        }

        // 2. Si no es URL HTTP o falló, buscar fichero físico local
        if (in == null) {
            File f = resolverFicheroLocal(archivo.getUrlArchivo());
            if (f != null && f.exists() && f.isFile()) {
                res.setContentLengthLong(f.length());
                in = new FileInputStream(f);
            }
        }

        // 3. Fallback a Supabase Storage público si solo teníamos el UUID
        if (in == null && archivo.getUrlArchivo() != null && !archivo.getUrlArchivo().isBlank()
                && com.miportafolio.config.SupabaseConfig.isConfigured()) {
            try {
                String supabaseUrl = com.miportafolio.config.SupabaseConfig.getUrl()
                        + "/storage/v1/object/public/"
                        + com.miportafolio.config.SupabaseConfig.getBucket()
                        + "/" + archivo.getUrlArchivo();
                java.net.URL url = new java.net.URI(supabaseUrl).toURL();
                java.net.URLConnection conn = url.openConnection();
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(20000);
                in = conn.getInputStream();
                long len = conn.getContentLengthLong();
                if (len > 0) res.setContentLengthLong(len);
            } catch (Exception e) {
                System.err.println("[VISOR] Fallback a Supabase falló: " + e.getMessage());
            }
        }

        if (in == null) {
            res.sendError(HttpServletResponse.SC_NOT_FOUND, "Fichero físico no encontrado");
            return;
        }

        // 4. Streaming con búfer eficiente al navegador (para renderizado progresivo inmediato)
        try (InputStream bin = new BufferedInputStream(in);
             OutputStream out = res.getOutputStream()) {
            byte[] buf = new byte[32768];
            int read;
            while ((read = bin.read(buf)) != -1) {
                out.write(buf, 0, read);
            }
            out.flush();
        }
    }

    /* ── helpers ─────────────────────────────────────────── */

    private File resolverFicheroLocal(String urlArchivo) {
        if (urlArchivo == null || urlArchivo.isBlank()) return null;

        // Rutas candidatas
        String uploadDir = getServletContext().getRealPath("/uploads");
        File[] candidatos = new File[] {
            new File(uploadDir, urlArchivo),
            new File("/usr/local/tomcat/uploads", urlArchivo),
            new File(System.getProperty("java.io.tmpdir"), urlArchivo),
            new File(getServletContext().getRealPath("/"), urlArchivo)
        };

        for (File c : candidatos) {
            if (c.exists() && c.isFile()) {
                return c;
            }
        }
        return null;
    }

    public static String detectarMime(String nombre) {
        if (nombre == null) return "application/octet-stream";
        String n = nombre.toLowerCase();

        // Documentos
        if (n.endsWith(".pdf"))  return "application/pdf";
        if (n.endsWith(".docx")) return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        if (n.endsWith(".doc"))  return "application/msword";
        if (n.endsWith(".pptx")) return "application/vnd.openxmlformats-officedocument.presentationml.presentation";
        if (n.endsWith(".ppt"))  return "application/vnd.ms-powerpoint";
        if (n.endsWith(".xlsx")) return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
        if (n.endsWith(".xls"))  return "application/vnd.ms-excel";

        // Imágenes
        if (n.endsWith(".png"))  return "image/png";
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        if (n.endsWith(".webp")) return "image/webp";
        if (n.endsWith(".gif"))  return "image/gif";
        if (n.endsWith(".svg"))  return "image/svg+xml";
        if (n.endsWith(".bmp"))  return "image/bmp";
        if (n.endsWith(".ico"))  return "image/x-icon";

        // Audio
        if (n.endsWith(".mp3"))  return "audio/mpeg";
        if (n.endsWith(".wav"))  return "audio/wav";
        if (n.endsWith(".ogg"))  return "audio/ogg";

        // Texto / Código
        if (n.endsWith(".txt"))  return "text/plain; charset=UTF-8";
        if (n.endsWith(".json")) return "application/json; charset=UTF-8";
        if (n.endsWith(".xml"))  return "application/xml; charset=UTF-8";
        if (n.endsWith(".sql"))  return "text/plain; charset=UTF-8";
        if (n.endsWith(".java")) return "text/plain; charset=UTF-8";
        if (n.endsWith(".html") || n.endsWith(".htm")) return "text/html; charset=UTF-8";
        if (n.endsWith(".css"))  return "text/css; charset=UTF-8";
        if (n.endsWith(".md"))   return "text/markdown; charset=UTF-8";

        // Comprimidos
        if (n.endsWith(".zip"))  return "application/zip";
        if (n.endsWith(".rar"))  return "application/x-rar-compressed";

        return "application/octet-stream";
    }

    private int resolverIdDesdeUrl(HttpServletRequest req) {
        String idParam = req.getParameter("id");
        if (idParam != null && !idParam.isBlank()) {
            try { return Integer.parseInt(idParam.trim()); }
            catch (NumberFormatException ignored) {}
        }
        String pathInfo = req.getPathInfo();
        if (pathInfo != null && pathInfo.length() > 1) {
            try { return Integer.parseInt(pathInfo.substring(1)); }
            catch (NumberFormatException ignored) {}
        }
        return -1;
    }
}
