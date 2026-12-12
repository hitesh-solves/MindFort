package com.mindfort.mindfort.controller;

import com.mindfort.mindfort.entity.AppUser;
import com.mindfort.mindfort.service.ApiException;
import com.mindfort.mindfort.service.MindfortService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.util.Collections;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class MindfortController {

    private final MindfortService service;

    public MindfortController(MindfortService service) {
        this.service = service;
    }

    private AppUser requireUser(Authentication auth) {
        if (auth == null || !(auth.getPrincipal() instanceof AppUser user)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Authentication required.");
        }
        return user;
    }

    private static String stringValue(Object value, String fallback) {
        if (value == null) {
            return fallback;
        }
        String s = String.valueOf(value).trim();
        return s.isEmpty() ? fallback : s;
    }

    @PostMapping("/device/pair")
    public Map<String, Object> pair(Authentication auth) {
        return service.createPairCode(requireUser(auth));
    }

    @PostMapping("/device/pair/redeem")
    public Map<String, Object> pairRedeem(@RequestBody Map<String, String> body) {
        return service.redeemPairCode(body.get("code"));
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        return Map.of("status", "ok", "service", "mindfort-spring-api");
    }

    @GetMapping("/device/rules")
    public Map<String, Object> getDeviceRules(Authentication auth) {
        return service.getDeviceRules(requireUser(auth));
    }

    @GetMapping("/user/data")
    public Map<String, Object> getUserData(Authentication auth) {
        return service.getUserData(requireUser(auth));
    }

    @PutMapping("/user/data")
    public Map<String, Object> saveUserData(Authentication auth, @RequestBody Map<String, Object> body) {
        return service.saveUserData(requireUser(auth), body);
    }

    @GetMapping("/protection/status")
    public Map<String, Object> protectionStatus(Authentication auth) {
        return service.protectionStatus(requireUser(auth));
    }

    @PostMapping("/protection/start")
    public Map<String, Object> startProtection(Authentication auth, @RequestBody Map<String, Object> body) {
        Object raw = body.get("days");
        int days;
        try { days = raw instanceof Number n ? n.intValue() : Integer.parseInt(String.valueOf(raw)); }
        catch (RuntimeException ex) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose a whole number of days from 1 to 365.");
        }
        return service.startUninstallProtection(requireUser(auth), days);
    }

    /** Overview of the mode-dependent Uninstall Protection disable process. */
    @GetMapping("/protection/disable/status")
    public Map<String, Object> uninstallDisableStatus(Authentication auth) {
        return service.uninstallDisableStatus(requireUser(auth));
    }

    /** Begin disabling Uninstall Protection (approval request or randomized confirmation). */
    @PostMapping("/protection/disable/request")
    public Map<String, Object> startUninstallDisable(Authentication auth) {
        return service.startUninstallDisable(requireUser(auth));
    }

    /** Complete the Myself-mode confirmation. The waiting period is enforced server-side. */
    @PostMapping("/protection/disable/confirm")
    public Map<String, Object> confirmUninstallDisable(Authentication auth,
            @RequestBody Map<String, Object> body) {
        String phrase = body.get("phrase") == null ? null : String.valueOf(body.get("phrase"));
        return service.confirmUninstallDisable(requireUser(auth), phrase);
    }

    @DeleteMapping("/accountability/partner")
    public Map<String, Object> removeAccountabilityPartner(Authentication auth) {
        return service.removeAccountabilityPartner(requireUser(auth));
    }

    /** Owner-visible status of the pending Accountability-Partner removal request. */
    @GetMapping("/accountability/partner/removal-status")
    public Map<String, Object> partnerRemovalStatus(Authentication auth) {
        return service.partnerRemovalStatus(requireUser(auth));
    }

    /**
     * Documented recovery path for an inaccessible partner. Only works when Uninstall
     * Protection is inactive, and is audit-logged.
     */
    @PostMapping("/accountability/partner/recovery")
    public Map<String, Object> recoverAccountabilityPartner(Authentication auth) {
        return service.recoverAccountabilityPartner(requireUser(auth));
    }

    @GetMapping("/settings")
    public Map<String, Object> getSettings(Authentication auth) {
        return service.getSettings(requireUser(auth));
    }

    @PutMapping("/settings")
    public Map<String, Object> updateSettings(Authentication auth, @RequestBody Map<String, Object> body) {
        return service.updateSettings(requireUser(auth), body);
    }

    @GetMapping("/blocklist")
    @SuppressWarnings("unchecked")
    public Map<String, Object> getBlocklist(
            Authentication auth,
            @RequestParam(required = false) String listType,
            @RequestParam(required = false) String itemType
    ) {
        Map<String, Object> lists = service.getLists(requireUser(auth));
        if (listType != null && !listType.isBlank()) {
            String lk = listType.trim().toLowerCase();
            if (!"block".equals(lk) && !"white".equals(lk)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "listType must be block or white.");
            }
            Map<String, Object> sub = (Map<String, Object>) lists.get(lk);
            if (itemType != null && !itemType.isBlank()) {
                String ik = itemType.trim().toLowerCase();
                if ("app".equals(ik)) ik = "apps";
                if ("site".equals(ik)) ik = "sites";
                if (!"apps".equals(ik) && !"sites".equals(ik)) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "itemType must be apps or sites.");
                }
                return Map.of("items", sub.get(ik));
            }
            return sub;
        }
        return lists;
    }

    @PostMapping("/blocklist")
    public ResponseEntity<Map<String, Object>> addBlockRule(Authentication auth, @RequestBody Map<String, Object> body) {
        Map<String, Object> res = service.addBlockRule(
                requireUser(auth),
                stringValue(body.get("listType"), "block"),
                stringValue(body.get("itemType"), "sites"),
                stringValue(body.get("value"), null),
                stringValue(body.get("category"), null),
                body
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(res);
    }

    @PutMapping("/blocklist")
    public Map<String, Object> updateBlockRule(Authentication auth, @RequestBody Map<String, Object> body) {
        return service.updateBlockRule(
                requireUser(auth),
                stringValue(body.get("listType"), "block"),
                stringValue(body.get("itemType"), "sites"),
                stringValue(body.get("oldValue"), null),
                stringValue(body.get("newValue"), null),
                body
        );
    }

    @DeleteMapping("/blocklist")
    public Map<String, Object> deleteBlockRule(
            Authentication auth,
            @RequestParam(required = false) String listType,
            @RequestParam(required = false) String itemType,
            @RequestParam(required = false) String value,
            @RequestBody(required = false) Map<String, String> body
    ) {
        String lt = listType != null ? listType : (body != null ? body.get("listType") : null);
        String it = itemType != null ? itemType : (body != null ? body.get("itemType") : null);
        String val = value != null ? value : (body != null ? body.get("value") : null);
        return service.removeBlockRule(requireUser(auth), lt, it, val);
    }

    @PostMapping("/rules/evaluate")
    public Map<String, Object> evaluateRule(Authentication auth, @RequestBody Map<String, String> body) {
        return service.evaluateTarget(requireUser(auth), body.get("target"), body.get("type"));
    }

    @GetMapping("/schedules")
    public List<Map<String, Object>> getSchedules(Authentication auth) {
        return service.getSchedules(requireUser(auth));
    }

    @PostMapping("/schedules")
    public ResponseEntity<Map<String, Object>> createSchedule(Authentication auth, @RequestBody Map<String, Object> body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.createSchedule(requireUser(auth), body));
    }

    @PutMapping("/schedules/{id}")
    public Map<String, Object> updateSchedule(
            Authentication auth,
            @PathVariable String id,
            @RequestBody Map<String, Object> body
    ) {
        return service.updateSchedule(requireUser(auth), id, body);
    }

    @DeleteMapping("/schedules/{id}")
    public Map<String, Object> deleteSchedule(Authentication auth, @PathVariable String id) {
        service.deleteSchedule(requireUser(auth), id);
        return Map.of("deleted", true);
    }

    @GetMapping("/focus")
    public Map<String, Object> getFocus(Authentication auth) {
        Map<String, Object> active = service.getActiveFocus(requireUser(auth));
        return active == null ? Collections.singletonMap("focus", null) : Map.of("focus", active);
    }

    @PostMapping("/focus/start")
    public ResponseEntity<Map<String, Object>> startFocus(Authentication auth, @RequestBody Map<String, Object> body) {
        Object rawMins = body.get("durationMinutes");
        int mins;
        if (rawMins instanceof Number n) {
            mins = n.intValue();
        } else if (rawMins != null) {
            try {
                mins = Integer.parseInt(String.valueOf(rawMins).trim());
            } catch (NumberFormatException ex) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Duration must be a whole number between 1 and 240.");
            }
        } else {
            throw new ApiException(HttpStatus.BAD_REQUEST, "durationMinutes is required.");
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("focus", service.startFocus(requireUser(auth), mins)));
    }

    @PostMapping("/focus/stop")
    public Map<String, Object> stopFocus(Authentication auth) {
        service.stopFocus(requireUser(auth));
        return Collections.singletonMap("focus", null);
    }

    private static String requestBaseUrl(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        String host = request.getServerName();
        if (host == null || "localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host)) {
            return null;
        }
        try {
            return ServletUriComponentsBuilder.fromContextPath(request).build().toUriString();
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    @PostMapping("/accountability/friend/request")
    public Map<String, Object> friendRequest(
            Authentication auth,
            @RequestBody Map<String, String> body,
            HttpServletRequest request
    ) {
        return service.requestApproval(
                requireUser(auth), body.get("featureLabel"), body.get("featureKey"), requestBaseUrl(request));
    }

    @PostMapping("/accountability/friend/status")
    public Map<String, Object> friendStatus(Authentication auth, @RequestBody Map<String, String> body) {
        return service.approvalStatus(requireUser(auth), body.get("featureKey"));
    }

    @PostMapping("/accountability/friend/consume")
    public Map<String, Object> friendConsume(Authentication auth, @RequestBody Map<String, String> body) {
        Map<String, Object> res = new java.util.LinkedHashMap<>();
        res.put("consumed", service.consumeApproval(requireUser(auth), body.get("featureKey")));
        return res;
    }

    // Public approval-link endpoints: the emailed token is the credential.
    @GetMapping("/accountability/approve/info")
    public Map<String, Object> approveInfo(@RequestParam String token) {
        return service.approvalInfo(token);
    }

    @PostMapping("/accountability/approve")
    public Map<String, Object> approveRespond(@RequestBody Map<String, String> body) {
        String decision = body.get("decision");
        if (!"approve".equalsIgnoreCase(decision) && !"reject".equalsIgnoreCase(decision)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Decision must be approve or reject.");
        }
        return service.respondToApproval(body.get("token"), "approve".equalsIgnoreCase(decision));
    }

    @GetMapping(value = "/accountability/approve/action", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> approvalActionPage(@RequestParam String token, @RequestParam String decision) {
        if (!"approve".equalsIgnoreCase(decision) && !"reject".equalsIgnoreCase(decision)) {
            return htmlError(HttpStatus.BAD_REQUEST, "MindFort approval request", "Invalid authorization decision.");
        }
        try {
            Map<String, Object> info = service.approvalInfo(token);
            String action = decision.toLowerCase(java.util.Locale.ROOT);
            String verb = "approve".equals(action) ? "Accept" : "Reject";
            String body = "<!doctype html><html lang='en'><meta charset='utf-8'>"
                    + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                    + "<title>MindFort approval request</title><body style='font:16px Arial,sans-serif;color:#28313b;background:#f6f7f9;padding:32px'>"
                    + "<main style='max-width:520px;margin:8vh auto;background:#fff;padding:32px;border-radius:14px'>"
                    + "<h1 style='color:#ef5b4e'>MindFort approval request</h1><p><strong>"
                    + htmlEscape(String.valueOf(info.get("requesterEmail"))) + "</strong> asked to change protected setting: <strong>"
                    + htmlEscape(String.valueOf(info.get("featureLabel"))) + "</strong>.</p>"
                    + "<p>Confirm to " + verb.toLowerCase(java.util.Locale.ROOT)
                    + " this one change. Opening the email link alone does not record a decision.</p>"
                    + "<form method='post' action='/api/accountability/approve/action'>"
                    + "<input type='hidden' name='token' value='" + htmlEscape(token) + "'>"
                    + "<input type='hidden' name='decision' value='" + action + "'>"
                    + "<button type='submit' style='background:#ef5b4e;color:#fff;border:0;border-radius:7px;padding:12px 22px;font-size:16px'>Confirm "
                    + verb + "</button></form></main></body></html>";
            return safeInviteHtml(body);
        } catch (ApiException ex) {
            return htmlError(ex.getStatus(), "MindFort approval request", ex.getMessage());
        }
    }

    @PostMapping(value = "/accountability/approve/action", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE,
            produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> approvalActionSubmit(@RequestParam String token, @RequestParam String decision) {
        if (!"approve".equalsIgnoreCase(decision) && !"reject".equalsIgnoreCase(decision)) {
            return htmlError(HttpStatus.BAD_REQUEST, "MindFort approval updated", "Invalid authorization decision.");
        }
        try {
            Map<String, Object> result = service.respondToApproval(token, "approve".equalsIgnoreCase(decision));
            boolean approved = "approved".equals(result.get("decision"));
            boolean executed = Boolean.TRUE.equals(result.get("executed"));
            String heading = approved ? (executed ? "Approved and applied" : "Approved") : "Rejected";
            String detail = approved
                    ? (executed
                        ? "The requested change has been applied on the requester's account."
                        : "Your approval was recorded, but the change could not be applied automatically.")
                    : "The requested change was not made. The requester's settings are unchanged.";
            String body = "<!doctype html><html lang='en'><meta charset='utf-8'>"
                    + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                    + "<title>MindFort approval updated</title><body style='font:16px Arial,sans-serif;color:#28313b;background:#f6f7f9;padding:32px'>"
                    + "<main style='max-width:520px;margin:8vh auto;background:#fff;padding:32px;border-radius:14px'>"
                    + "<h1 style='color:#ef5b4e'>Request " + heading + "</h1><p>" + detail
                    + " This response was recorded for this one request only.</p></main></body></html>";
            return safeInviteHtml(body);
        } catch (ApiException ex) {
            return htmlError(ex.getStatus(), "MindFort approval request", ex.getMessage());
        }
    }

    @PostMapping("/accountability/delay/start")
    public Map<String, Object> startDelay(Authentication auth, @RequestBody Map<String, String> body) {
        return service.startDelay(requireUser(auth), body.get("featureKey"));
    }

    @PostMapping("/accountability/myself/challenge")
    public Map<String, Object> myselfChallenge(Authentication auth, @RequestBody Map<String, String> body) {
        return service.startMyselfChallenge(requireUser(auth), body.get("featureKey"));
    }

    @PostMapping("/accountability/myself/verify")
    public Map<String, Object> verifyMyselfChallenge(Authentication auth, @RequestBody Map<String, String> body) {
        return service.verifyMyselfChallenge(requireUser(auth), body.get("featureKey"), body.get("response"));
    }

    /** Status of a persisted Myself challenge/waiting period for one action key. */
    @GetMapping("/accountability/myself/status")
    public Map<String, Object> myselfActionStatus(Authentication auth, @RequestParam String actionKey) {
        return service.myselfActionStatus(requireUser(auth), actionKey);
    }

    /** Start (or resume) a Myself confirmation for a protected action key. */
    @PostMapping("/accountability/myself/start")
    public Map<String, Object> startMyselfAction(Authentication auth, @RequestBody Map<String, String> body) {
        return service.startMyselfAction(requireUser(auth), body.get("actionKey"));
    }

    /** Submit the exact phrase for a Myself action; waiting period stays server-side. */
    @PostMapping("/accountability/myself/confirm")
    public Map<String, Object> confirmMyselfAction(Authentication auth, @RequestBody Map<String, String> body) {
        return service.confirmMyselfAction(requireUser(auth), body.get("actionKey"), body.get("phrase"));
    }

    @PostMapping("/accountability/delay/cancel")
    public Map<String, Object> cancelDelay(Authentication auth, @RequestBody Map<String, String> body) {
        return service.cancelDelay(requireUser(auth), body.get("featureKey"));
    }

    @GetMapping("/accountability/friends")
    public Map<String, Object> listFriends(Authentication auth) {
        return service.listFriends(requireUser(auth));
    }

    @PostMapping("/accountability/friends/invite")
    public Map<String, Object> inviteFriend(
            Authentication auth,
            @RequestBody Map<String, String> body,
            HttpServletRequest request
    ) {
        return service.inviteFriend(requireUser(auth), body.get("email"), requestBaseUrl(request));
    }

    @PostMapping("/accountability/friends/{id}/accept")
    public Map<String, Object> acceptFriend(Authentication auth, @PathVariable String id) {
        return service.respondToInvitation(requireUser(auth), id, true);
    }

    @PostMapping("/accountability/friends/{id}/reject")
    public Map<String, Object> rejectFriend(Authentication auth, @PathVariable String id) {
        return service.respondToInvitation(requireUser(auth), id, false);
    }

    @GetMapping("/accountability/invite/info")
    public Map<String, Object> emailInviteInfo(@RequestParam String token) {
        return service.emailInviteInfo(token);
    }

    @GetMapping(value = "/accountability/invite/action", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> inviteActionConfirmation(
            @RequestParam String token, @RequestParam String decision) {
        if (!"accept".equalsIgnoreCase(decision) && !"reject".equalsIgnoreCase(decision)) {
            return htmlError(HttpStatus.BAD_REQUEST, "MindFort invitation", "Invalid invitation action.");
        }
        try {
            Map<String, Object> info = service.emailInviteInfo(token);
            String inviter = htmlEscape(String.valueOf(info.get("inviterEmail")));
            String action = decision.toLowerCase(java.util.Locale.ROOT);
            String verb = "accept".equals(action) ? "Accept" : "Reject";
            String body = "<!doctype html><html lang='en'><meta charset='utf-8'>"
                    + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                    + "<title>MindFort invitation</title><body style='font:16px Arial,sans-serif;color:#28313b;background:#f6f7f9;padding:32px'>"
                    + "<main style='max-width:520px;margin:8vh auto;background:#fff;padding:32px;border-radius:14px'>"
                    + "<h1 style='color:#ef5b4e'>Accountability Partner request</h1><p><strong>" + inviter
                    + "</strong> invited you to connect on MindFort.</p><p>Confirm if you want to "
                    + verb.toLowerCase(java.util.Locale.ROOT) + " this request. Opening the email link alone does not change its status.</p>"
                    + "<form method='post' action='/api/accountability/invite/action'>"
                    + "<input type='hidden' name='token' value='" + htmlEscape(token) + "'>"
                    + "<input type='hidden' name='decision' value='" + action + "'>"
                    + "<button style='background:#ef5b4e;color:white;border:0;border-radius:7px;padding:12px 22px;font-size:16px' type='submit'>Confirm "
                    + verb + "</button></form></main></body></html>";
            return safeInviteHtml(body);
        } catch (ApiException ex) {
            return htmlError(ex.getStatus(), "MindFort invitation", ex.getMessage());
        }
    }

    @PostMapping(value = "/accountability/invite/action", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE,
            produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> respondToInviteFromEmail(
            @RequestParam String token, @RequestParam String decision) {
        if (!"accept".equalsIgnoreCase(decision) && !"reject".equalsIgnoreCase(decision)) {
            return htmlError(HttpStatus.BAD_REQUEST, "MindFort invitation", "Invalid invitation action.");
        }
        try {
            Map<String, Object> result = service.respondEmailInvitePublic(token, "accept".equalsIgnoreCase(decision));
            String status = "accepted".equals(result.get("status")) ? "Accepted" : "Rejected";
            String body = "<!doctype html><html lang='en'><meta charset='utf-8'>"
                    + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                    + "<title>MindFort invitation updated</title><body style='font:16px Arial,sans-serif;color:#28313b;background:#f6f7f9;padding:32px'>"
                    + "<main style='max-width:520px;margin:8vh auto;background:#fff;padding:32px;border-radius:14px'>"
                    + "<h1 style='color:#ef5b4e'>Invitation " + status + "</h1><p>Your response was recorded. You can close this page.</p>"
                    + "</main></body></html>";
            return safeInviteHtml(body);
        } catch (ApiException ex) {
            return htmlError(ex.getStatus(), "MindFort invitation", ex.getMessage());
        }
    }

    private static ResponseEntity<String> htmlError(HttpStatus status, String title, String message) {
        String body = "<!doctype html><html lang='en'><meta charset='utf-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<title>" + htmlEscape(title) + "</title><body style='font:16px Arial,sans-serif;color:#28313b;background:#f6f7f9;padding:32px'>"
                + "<main style='max-width:520px;margin:8vh auto;background:#fff;padding:32px;border-radius:14px'>"
                + "<h1 style='color:#ef5b4e'>" + htmlEscape(title) + "</h1><p>" + htmlEscape(message == null ? "Request could not be completed." : message) + "</p>"
                + "</main></body></html>";
        return safeInviteHtml(body, status);
    }

    private static ResponseEntity<String> safeInviteHtml(String body) {
        return safeInviteHtml(body, HttpStatus.OK);
    }

    private static ResponseEntity<String> safeInviteHtml(String body, HttpStatus status) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.TEXT_HTML);
        headers.setCacheControl("no-store");
        headers.set("Referrer-Policy", "no-referrer");
        headers.set("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'");
        return new ResponseEntity<>(body, headers, status);
    }

    private static String htmlEscape(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    @PostMapping("/accountability/invite/respond-public")
    public Map<String, Object> respondEmailInvitePublic(@RequestBody Map<String, Object> body) {
        String token = body.get("token") == null ? null : String.valueOf(body.get("token"));
        boolean accept = Boolean.parseBoolean(String.valueOf(body.get("accept")));
        return service.respondEmailInvitePublic(token, accept);
    }

    @PostMapping("/accountability/invite/respond")
    public Map<String, Object> respondEmailInvite(Authentication auth, @RequestBody Map<String, Object> body) {
        String token = body.get("token") == null ? null : String.valueOf(body.get("token"));
        boolean accept = Boolean.parseBoolean(String.valueOf(body.get("accept")));
        return service.respondEmailInvite(requireUser(auth), token, accept);
    }

    @GetMapping("/accountability/invites")
    public Map<String, Object> listEmailInvites(Authentication auth) {
        return service.listEmailInvites(requireUser(auth));
    }

    @PostMapping("/accountability/invites/{id}/respond")
    public Map<String, Object> respondEmailInviteById(Authentication auth,
            @PathVariable String id, @RequestBody Map<String, Object> body) {
        boolean accept = Boolean.parseBoolean(String.valueOf(body.get("accept")));
        return service.respondEmailInviteById(requireUser(auth), id, accept);
    }

    @DeleteMapping("/accountability/invites/{id}")
    public Map<String, Object> revokeEmailInvite(Authentication auth, @PathVariable String id) {
        return service.revokeEmailInvite(requireUser(auth), id);
    }

    @DeleteMapping("/dev/invite-cleanup")
    public Map<String, Object> devCleanupInvites(Authentication auth,
            @RequestParam String email) {
        return service.devCleanupInvites(requireUser(auth), email);
    }

    @DeleteMapping("/accountability/friends/{id}")
    public Map<String, Object> removeFriend(Authentication auth, @PathVariable String id) {
        return service.removeFriend(requireUser(auth), id);
    }

    /** Partner-approval status for removing one specific blocklist rule. */
    @GetMapping("/accountability/blocklist/approval")
    public Map<String, Object> blocklistApproval(Authentication auth,
            @RequestParam String listType, @RequestParam String itemType, @RequestParam String value) {
        return service.blocklistApprovalStatus(requireUser(auth), listType, itemType, value);
    }

}
