CREATE DATABASE evento_assento_db;
CREATE DATABASE reserva_db;
CREATE DATABASE pagamento_db;
CREATE DATABASE notificacao_db;
-- A migração do Reservas concede acesso ao papel "postgres". Ele só existe quando DB_USER=postgres;
-- com outro usuário, sem este papel o Flyway falha. Cria o papel apenas se faltar.
DO $$
BEGIN
  IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'postgres') THEN
    CREATE ROLE postgres;
  END IF;
END
$$;
