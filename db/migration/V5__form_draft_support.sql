INSERT INTO document_types(code, name) VALUES
    ('DEMO_A', 'Tài liệu thử nghiệm A'),
    ('DEMO_B', 'Tài liệu thử nghiệm B');

-- SELECT FOR UPDATE requires UPDATE privileges. Do not grant catalog writes to the API.
CREATE FUNCTION public.lock_form_procedure(procedure_code text) RETURNS uuid
LANGUAGE sql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
    SELECT id FROM public.procedures WHERE code = procedure_code AND active FOR UPDATE
$$;
REVOKE ALL ON FUNCTION public.lock_form_procedure(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.lock_form_procedure(text) TO officer_api;
