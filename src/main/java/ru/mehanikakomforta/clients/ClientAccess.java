package ru.mehanikakomforta.clients;

import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import ru.mehanikakomforta.leads.AdminGuard;

public final class ClientAccess {

    private ClientAccess() {
    }

    public static boolean signedIn() {
        return AdminGuard.signedIn();
    }

    public static String actor() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || authentication.getName() == null || authentication.getName().isBlank()) {
            return "director";
        }
        return authentication.getName();
    }

    public static boolean canConvert() {
        return signedIn() && role().equals("director");
    }

    public static boolean canReadClients() {
        return canConvert();
    }

    public static boolean authenticated() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null
                && authentication.isAuthenticated()
                && !(authentication instanceof AnonymousAuthenticationToken);
    }

    public static boolean canReadContract() {
        if (!authenticated()) {
            return false;
        }
        String role = role();
        return "director".equals(role) || "rop".equals(role) || "manager".equals(role) || "accountant".equals(role);
    }

    public static boolean canWriteContract(String owner) {
        if (!authenticated()) {
            return false;
        }
        String role = role();
        if ("director".equals(role) || "rop".equals(role)) {
            return true;
        }
        return "manager".equals(role) && owner != null && owner.equals(actor());
    }

    public static boolean canReadThisContract(String owner) {
        if (!canReadContract()) {
            return false;
        }
        if ("manager".equals(role())) {
            return owner != null && owner.equals(actor());
        }
        return "director".equals(role()) || "rop".equals(role()) || "accountant".equals(role());
    }

    private static String role() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null) {
            return "";
        }
        boolean director = authentication.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority())
                        || "ROLE_DIRECTOR".equals(authority.getAuthority()));
        if (director) {
            return "director";
        }
        return authentication.getAuthorities().stream()
                .map(authority -> authority.getAuthority().replace("ROLE_", "").toLowerCase())
                .findFirst()
                .orElse("");
    }
}
