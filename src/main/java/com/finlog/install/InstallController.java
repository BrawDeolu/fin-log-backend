package com.finlog.install;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Public health check: 200 when the database is reachable, 503 otherwise. */
@RestController
@RequiredArgsConstructor
public class InstallController {

    private final InstallStatusService installStatusService;

    @GetMapping("/install/status")
    public ResponseEntity<InstallStatusResponse> getInstallStatus() {
        InstallStatusResponse response = installStatusService.checkInstall();
        HttpStatus httpStatus = response.databaseConnected() ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE;
        return ResponseEntity.status(httpStatus).body(response);
    }
}
