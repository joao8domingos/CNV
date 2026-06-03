#!/bin/bash
source config.sh

# Instalar Java 11
cmd="sudo yum update -y; sudo yum install java-11-amazon-corretto-devel.x86_64 -y;"
ssh -o StrictHostKeyChecking=no -i $AWS_EC2_SSH_KEYPAR_PATH ec2-user@$(cat instance.dns) "$cmd"

# Criar diretório na VM
ssh -o StrictHostKeyChecking=no -i $AWS_EC2_SSH_KEYPAR_PATH ec2-user@$(cat instance.dns) \
    "mkdir -p /home/ec2-user/cnv"

# Copiar os JARs — $DIR/../ sobe um nível para cnv-26-gxx/
scp -o StrictHostKeyChecking=no -i $AWS_EC2_SSH_KEYPAR_PATH \
    $DIR/../webserver/target/webserver-1.0.0-SNAPSHOT-jar-with-dependencies.jar \
    ec2-user@$(cat instance.dns):/home/ec2-user/cnv/

scp -o StrictHostKeyChecking=no -i $AWS_EC2_SSH_KEYPAR_PATH \
    $DIR/../javassist/target/JavassistWrapper-1.0-jar-with-dependencies.jar \
    ec2-user@$(cat instance.dns):/home/ec2-user/cnv/

# Confirmar que os JARs chegaram
ssh -o StrictHostKeyChecking=no -i $AWS_EC2_SSH_KEYPAR_PATH ec2-user@$(cat instance.dns) \
    "ls -la /home/ec2-user/cnv/"

# Criar script de arranque e configurar systemd
ssh -o StrictHostKeyChecking=no -i $AWS_EC2_SSH_KEYPAR_PATH ec2-user@$(cat instance.dns) << 'ENDSSH'

cat > /home/ec2-user/cnv/start-webserver.sh << 'EOF'
#!/bin/bash
cd /home/ec2-user/cnv
java -cp webserver-1.0.0-SNAPSHOT-jar-with-dependencies.jar \
     -Xbootclasspath/a:JavassistWrapper-1.0-jar-with-dependencies.jar \
     -javaagent:JavassistWrapper-1.0-jar-with-dependencies.jar=WorkloadICount:pt.ulisboa.tecnico.cnv.fractals,pt.ulisboa.tecnico.cnv.grayscott,pt.ulisboa.tecnico.cnv.dna:output \
     pt.ulisboa.tecnico.cnv.webserver.WebServer >> /home/ec2-user/cnv/webserver.log 2>&1
EOF

chmod +x /home/ec2-user/cnv/start-webserver.sh

sudo bash -c 'cat > /etc/systemd/system/webserver.service << EOF
[Unit]
Description=CNV WebServer
After=network.target

[Service]
Type=simple
User=ec2-user
ExecStart=/home/ec2-user/cnv/start-webserver.sh
Restart=on-failure
RestartSec=5

[Install]
WantedBy=multi-user.target
EOF'

sudo systemctl daemon-reload
sudo systemctl enable webserver
sudo systemctl start webserver

# Confirmar que arrancou
sleep 3
sudo systemctl status webserver

ENDSSH
