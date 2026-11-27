package com.example.tamagotchi.api;
import com.example.tamagotchi.service.IdempotentPetActionService;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.security.Principal;
import java.util.UUID;

@RestController
@RequestMapping("/api/pets")
public class IdempotentPetActionController {
 private final IdempotentPetActionService actions;
 public IdempotentPetActionController(IdempotentPetActionService actions){this.actions=actions;}
 @PostMapping("/{id}/actions/feed")
 @PreAuthorize("hasRole('PLAYER')")
 public ResponseEntity<PetResponse> feed(Principal principal,@PathVariable UUID id,
    @RequestHeader("Idempotency-Key") String rawKey){
  if(rawKey==null||!rawKey.matches("(?i)^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$"))
   throw new ApiException(HttpStatus.BAD_REQUEST,"Idempotency-Key должен быть UUID");
  var result=actions.feed(principal.getName(),id,UUID.fromString(rawKey));
  return ResponseEntity.ok().header("Idempotency-Replayed",Boolean.toString(result.replayed())).body(result.pet());
 }
}
