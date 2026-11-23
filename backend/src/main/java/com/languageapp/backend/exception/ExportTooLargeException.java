package com.languageapp.backend.exception;

public class ExportTooLargeException extends RuntimeException {
    public ExportTooLargeException() {
        super("Az adatexport meghaladja a 10 000 rekordos vagy 10 MiB-os letöltési keretet. Kérj külön exportot az " +
                "üzemeltetőtől; részleges fájlt nem készítettünk.");
    }
}
