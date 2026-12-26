-- Danh mục dùng chung cho Builder. Việc bắt buộc và giới hạn file nằm ở procedure_documents.
INSERT INTO document_types(code, name) VALUES
    ('APPLICATION_FORM', 'Giấy đề nghị hoặc thông báo đăng ký doanh nghiệp'),
    ('CHARTER', 'Điều lệ công ty'),
    ('MEMBER_LIST', 'Danh sách thành viên'),
    ('FOUNDING_SHAREHOLDER_LIST', 'Danh sách cổ đông sáng lập'),
    ('FOREIGN_INVESTOR_LIST', 'Danh sách nhà đầu tư nước ngoài'),
    ('BENEFICIAL_OWNER_LIST', 'Danh sách chủ sở hữu hưởng lợi'),
    ('INDIVIDUAL_LEGAL_DOC', 'Giấy tờ pháp lý của cá nhân'),
    ('ORGANIZATION_LEGAL_DOC', 'Giấy tờ pháp lý của tổ chức'),
    ('REPRESENTATIVE_APPOINTMENT', 'Văn bản cử người đại diện'),
    ('INVESTMENT_CERTIFICATE', 'Giấy chứng nhận đăng ký đầu tư'),
    ('OWNER_DECISION', 'Nghị quyết hoặc quyết định của chủ sở hữu'),
    ('FILING_AUTHORIZATION', 'Văn bản ủy quyền nộp hồ sơ')
ON CONFLICT (code) DO NOTHING;
