package com.example.tamagotchi.service;
import com.example.tamagotchi.api.*;
import com.example.tamagotchi.domain.PetStatus;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.sql.SQLException;
import java.util.*;

@Service
public class IdempotentPetActionService {
 private static final String OP="feed-pet-v1";
 private final JdbcTemplate jdbc; private final PetService pets;
 public IdempotentPetActionService(JdbcTemplate jdbc,PetService pets){this.jdbc=jdbc;this.pets=pets;}
 public record Result(PetResponse pet,boolean replayed){}
 private record Saved(String fingerprint,UUID id,String name,String species,int hunger,int happiness,int health,PetStatus status,boolean expired){}
 @Transactional(isolation=Isolation.READ_COMMITTED,timeout=3)
 public Result feed(String principal,UUID petId,UUID key){
  if(principal==null||principal.isBlank()) throw new ApiException(HttpStatus.UNAUTHORIZED,"Не определён пользователь");
  jdbc.execute("SET LOCAL lock_timeout = '1000ms'");
  jdbc.execute("SET LOCAL statement_timeout = '2000ms'");
  String fingerprint=hash(petId+"|feed|portion=20");
  int inserted;
  try {
   inserted=jdbc.update(""" 
    INSERT INTO pet_action_idempotency(principal_id,operation,operation_key,request_fingerprint,state)
    VALUES (?,?,?,?,'IN_PROGRESS') ON CONFLICT DO NOTHING
    """,principal,OP,key,fingerprint);
  } catch(DataAccessException ex){
   if(ex.getMostSpecificCause() instanceof SQLException sql && "55P03".equals(sql.getSQLState()))
    throw new ApiException(HttpStatus.CONFLICT,"Действие с этим ключом ещё выполняется");
   throw ex;
  }
  if(inserted==0){
   Saved saved=jdbc.queryForObject("""
    SELECT request_fingerprint,pet_id,response_name,response_species,response_hunger,response_happiness,
    response_health,response_status,(expires_at<=clock_timestamp()) AS expired
    FROM pet_action_idempotency WHERE principal_id=? AND operation=? AND operation_key=?
    """,(r,n)->new Saved(r.getString(1),r.getObject(2,UUID.class),r.getString(3),r.getString(4),
      r.getInt(5),r.getInt(6),r.getInt(7),PetStatus.valueOf(r.getString(8)),r.getBoolean(9)),principal,OP,key);
   if(saved.expired()) throw new ApiException(HttpStatus.GONE,"Срок ключа идемпотентности истёк");
   if(!saved.fingerprint().equals(fingerprint)) throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,"Ключ уже использован для другого действия");
   return new Result(new PetResponse(saved.id(),saved.name(),saved.species(),saved.hunger(),saved.happiness(),saved.health(),saved.status()),true);
  }
  PetResponse pet=pets.feed(petId);
  int updated=jdbc.update("""
   UPDATE pet_action_idempotency SET state='COMPLETED',pet_id=?,response_name=?,response_species=?,
   response_hunger=?,response_happiness=?,response_health=?,response_status=?
   WHERE principal_id=? AND operation=? AND operation_key=?
   """,pet.id(),pet.name(),pet.species(),pet.hunger(),pet.happiness(),pet.health(),pet.status().name(),principal,OP,key);
  if(updated!=1) throw new IllegalStateException("Не сохранён результат действия");
  return new Result(pet,false);
 }
 private static String hash(String s){
  try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));}
  catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}
 }
}
